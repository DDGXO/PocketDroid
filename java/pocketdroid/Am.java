// Some texts follow Android (Apache-2.0), see NOTICE
package pocketdroid;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.content.res.CompatibilityInfo;
import android.content.res.Configuration;
import android.os.*;
import android.util.Log;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;

/** Activity manager for one app in one process: services, broadcasts and providers. */
public abstract class Am extends IActivityManager.Stub {
    /** The main looper of another process that runs in this one: its services and receivers
     *  live there, not on the foreground app main thread they would otherwise flood. */
    private static final java.util.concurrent.ConcurrentHashMap<String, Handler> processHandlers = new java.util.concurrent.ConcurrentHashMap<>();
    static Handler processHandler(String process) {
        return processHandlers.computeIfAbsent(process == null ? "" : process, p -> {
            android.os.HandlerThread t = new android.os.HandlerThread("proc:" + p);
            t.start();
            return new Handler(t.getLooper());
        });
    }
    private static Am me;
    static Am get() { if (me == null) me = Sys.implement(Am.class); return me; }

    IApplicationThread app;
    static final int PROC_TOP = 2;
    /** Memory is short: the app gives back what it only keeps to be quicker, as it would on a small phone. */
    static void shortage(String level) { try { if (get().app != null) get().app.scheduleTrimMemory(Integer.parseInt(level)); } catch (RemoteException e) { } }
    static CompatibilityInfo compat() { return CompatibilityInfo.DEFAULT_COMPATIBILITY_INFO; }

    public void attachApplication(IApplicationThread t, long seq) {
        app = t;
        Probe test = Probe.asked(Boot.intent);
        // (`am instrument` has looked already, but others can start this process, too)
        if (test != null && (test.name == null || !test.name.getPackageName().equals(Pm.get().app.packageName))) {
            Apps.App of = test.name == null ? null : Apps.find(test.name.getPackageName());
            if (of == null || Apps.other(Boot.file, of)) { Log.e("pocketdroid", "Permission Denial: starting instrumentation " + test.name + ": it does not have a signature matching the target " + Pm.get().app.packageName); Probe.now = test = null; Boot.intent = ""; }
        }
        if (test != null && !test.name.getPackageName().equals(Pm.get().app.packageName)) try { Pm.get().read(Apps.find(test.name.getPackageName()).file); } catch (Exception e) { Log.e("pocketdroid", "instrument", e); }
        // how the device has to be held is up to what it begins with, and the app is to find it like that
        Atm.get().hold();
        if (test == null) Atm.get().begin(Boot.intent);
        try {
            Pm pm = Pm.get();
            ApplicationInfo ai = pm.getApplicationInfo(pm.app.packageName, 0x400 | 0x80, 0);
            Bundle core = new Bundle();
            core.putString("time_12_24", Boot.hours());
            core.putInt("debug_view_attributes", 0);
            t.bindApplication(ai.processName, ai, ProviderInfoList.fromList(pm.providers()), test == null ? null : test.name, null, test == null ? null : test.args, test, test == null ? null : Sys.implement(Probe.Hand.class), 0, false, false, false, false,
                new Configuration(Boot.config()), compat(), null, core, "unknown", null, null, new long[0]);
        } catch (RemoteException e) { throw new RuntimeException(e); }
        Boot.clock();
        Setelan.moved();
        Atm.get().go();
        bootCore();
    }

    /** Google services live in a persistent process that the system starts at boot; here they
     *  run beside the app, so the boot news is what starts them (checkin above all). Only the
     *  home screen and a core app send it, and not on the main thread: making their
     *  Application there would park input. */
    private void bootCore() {
        String pkg = Pm.get().app.packageName;
        boolean present = GApps.present(GApps.GMS), home = Pm.get().home();
        Log.i("pocketdroid", "boot core: pkg=" + pkg + " gms=" + present + " home=" + home);
        if (!present || !(home || GApps.core(pkg))) return;
        // boot news once, not at every change of app: the marker outlives this process
        java.io.File marker = new java.io.File("/data/system/boot-core");
        if (marker.exists() && System.currentTimeMillis() - marker.lastModified() < 120_000L) return;
        try { marker.getParentFile().mkdirs(); new java.io.FileOutputStream(marker).close(); marker.setLastModified(System.currentTimeMillis()); } catch (Exception e) { }
        new Thread(() -> {
            try { Thread.sleep(800); } catch (InterruptedException e) { return; }
            // Checkin first, the rest after it. On a phone the setup wizard has
            // checked in before Play first runs; here there is no wizard, so
            // without this Play's hygiene races checkin with android-id 0.
            // (deviceSettings still answers 404 after checkin; that is the
            // server refusing an unauthenticated device, not this race.)
            String[] first = { GApps.GMS, GApps.GSF, "com.google.android.partnersetup", "com.google.android.configupdater", "com.google.android.onetimeinitializer" };
            for (String action : new String[] { Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_BOOT_COMPLETED })
                for (String p : first) tell(new Intent(action).setPackage(p).addFlags(Intent.FLAG_RECEIVER_INCLUDE_BACKGROUND));
            java.io.File token = new java.io.File("/data/user/0/" + GApps.GMS + "/files/checkin_id_token");
            // GMS itself takes a minute to get to checkin on a fresh device,
            // and checkin another half minute: 90 s gave up before it landed
            // and told Play with android-id 0. A device that has checked in
            // before has the token already and does not wait at all.
            long till = System.currentTimeMillis() + 240_000L;
            while (token.length() == 0 && System.currentTimeMillis() < till) {
                try { Thread.sleep(500); } catch (InterruptedException e) { return; }
            }
            Log.i("pocketdroid", "boot core: checkin " + (token.length() > 0 ? "there" : "not there after 240 s") + ", telling the rest");
            Apps.indexSystem();
            java.util.HashSet<String> told = new java.util.HashSet<>(java.util.Arrays.asList(first));
            for (String action : new String[] { Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_BOOT_COMPLETED })
                for (Apps.App a : Apps.list()) if (!told.contains(a.pkg))
                    tell(new Intent(action).setPackage(a.pkg).addFlags(Intent.FLAG_RECEIVER_INCLUDE_BACKGROUND));
        }, "boot-core").start();
    }

    // ---- tests ----
    public void finishInstrumentation(IApplicationThread t, int code, Bundle results) {
        Probe p = Probe.now;
        if (p == null) return;
        p.instrumentationFinished(p.name, code, results);
        if (SystemProperties.getBoolean("debug.probe", false)) Runtime.getRuntime().halt(0);
        Sys.host("home");
    }
    public void startDelegateShellPermissionIdentity(int uid, String[] perms) { Probe.shell = Probe.now != null; Probe.only = perms == null ? null : new android.util.ArraySet<>(perms); }
    public void stopDelegateShellPermissionIdentity() { Probe.shell = false; Probe.only = null; }

    // ---- broadcasts ----
    static class Rec { IIntentReceiver r; IntentFilter f; String perm; }
    final ArrayList<Rec> recs = new ArrayList<>();
    static Intent battery() {
        Intent i = new Intent(Intent.ACTION_BATTERY_CHANGED);
        i.putExtra("level", 80); i.putExtra("scale", 100); i.putExtra("status", 3); i.putExtra("health", 2); i.putExtra("plugged", 0); i.putExtra("present", true); i.putExtra("voltage", 3900); i.putExtra("temperature", 280); i.putExtra("technology", "Li-ion");
        return i;
    }
    public Intent registerReceiverWithFeature(IApplicationThread c, String pkg, String feat, IIntentReceiver r, IntentFilter f, String perm, int user, int flags) {
        Intent sticky = null;
        if (f.hasAction(Intent.ACTION_BATTERY_CHANGED)) sticky = battery();
        else if (f.hasAction("android.net.conn.CONNECTIVITY_CHANGE")) sticky = new Intent("android.net.conn.CONNECTIVITY_CHANGE").putExtra("noConnectivity", !Misc.online());
        if (r != null) {
            Rec k = new Rec(); k.r = r; k.f = f; k.perm = perm; synchronized (recs) { recs.add(k); }
            if (sticky != null) try { app.scheduleRegisteredReceiver(r, sticky, -1, null, null, false, true, 0, PROC_TOP); } catch (RemoteException e) { }
        }
        return sticky;
    }
    public Intent registerReceiver(IApplicationThread c, String pkg, IIntentReceiver r, IntentFilter f, String perm, int user, int flags) { return registerReceiverWithFeature(c, pkg, null, r, f, perm, user, flags); }
    public void unregisterReceiver(IIntentReceiver r) { synchronized (recs) { for (int i = recs.size() - 1; i >= 0; i--) if (recs.get(i).r.asBinder() == r.asBinder()) recs.remove(i); } }
    public int broadcastIntentWithFeature(IApplicationThread c, String feat, Intent i, String type, IIntentReceiver done, int code, String data, Bundle ex, String[] perms, int op, Bundle opts, boolean serialized, boolean sticky, int user) {
        i = new Intent(i);
        ArrayList<Rec> here = new ArrayList<>();
        boolean mine = i.getPackage() == null || i.getPackage().equals(Pm.get().app.packageName);
        if (i.getComponent() == null && mine) synchronized (recs) { for (Rec k : recs) if (Pm.match(k.f, i, type) >= 0 && (c == null || holds(k.perm))) here.add(k); }
        ArrayList<ResolveInfo> named = new ArrayList<>();
        // since Android 8 a message for everybody reaches only those who listen at the moment, unless it needs a permission that only related apps have
        boolean all = c == null || i.getComponent() != null || i.getPackage() != null || (i.getFlags() & Intent.FLAG_RECEIVER_INCLUDE_BACKGROUND) != 0 || Pm.get().app.applicationInfo.targetSdkVersion < 26 || related(perms);
        if (Pm.get().app != null && all && (i.getFlags() & Intent.FLAG_RECEIVER_REGISTERED_ONLY) == 0) for (ResolveInfo r : Pm.get().receivers(i, type, 0)) {
            // those of other processes would be woken for news from the system; what the app sends to one of them arrives
            if (i.getComponent() == null && !Pm.main(r.activityInfo.processName) && !GApps.core(r.activityInfo.packageName)) continue;
            if (c != null && !holds(r.activityInfo.permission)) { Log.w("BroadcastQueue", "Permission Denial: broadcasting " + i + " requires " + r.activityInfo.permission + " due to receiver " + r.activityInfo.name); continue; }
            named.add(r);
        }
        if (perms != null) for (String p : perms) if (!holds(p)) { here.clear(); named.clear(); }
        if (serialized) {
            // one after the other, each with what the one before has made of it: those with the highest priority first
            Turn t = new Turn();
            t.i = i; t.code = code; t.data = data; t.ex = ex == null ? null : new Bundle(ex); t.done = done;
            t.rest.addAll(here); t.rest.addAll(named);
            t.rest.sort((a, b) -> urgent(b) - urgent(a));
            synchronized (turns) { turns.add(t); if (turns.size() > 1) return 0; }
            step(t);
            return 0;
        }
        try {
            for (Rec k : here) app.scheduleRegisteredReceiver(k.r, new Intent(i), code, data, ex, false, false, 0, PROC_TOP);
            for (ResolveInfo r : named) give(r, i, code, data, ex, false);
            if (done != null) app.scheduleRegisteredReceiver(done, i, code, data, ex, false, false, 0, PROC_TOP);
        } catch (RemoteException e) { Log.w("pocketdroid", "broadcast", e); }
        return 0;
    }
    private static boolean holds(String perm) { return perm == null || Pm.get().perm(perm, Pm.get().app.packageName) == 0; }
    private static boolean related(String[] perms) {
        if (perms == null || perms.length == 0) return false;
        for (String p : perms) { PermissionInfo x = Pm.permission(Pm.get().app, p); if (x == null || (x.protectionLevel & PermissionInfo.PROTECTION_MASK_BASE) != PermissionInfo.PROTECTION_SIGNATURE) return false; }
        return true;
    }
    private void give(ResolveInfo r, Intent i, int code, String data, Bundle ex, boolean turns) throws RemoteException {
        Intent j = new Intent(i); j.setComponent(new ComponentName(r.activityInfo.packageName, r.activityInfo.name));
        if (r.activityInfo.packageName.equals(Pm.get().app.packageName)) {
            Boot.beside(r.activityInfo.applicationInfo);
            app.scheduleReceiver(j, r.activityInfo, compat(), code, data, ex, turns, 0, PROC_TOP);
            return;
        }
        // A receiver of another package runs in that package's process on a phone: its crash
        // ends that process, not the app in front, and it sees its own process name and uid.
        // Here it is delivered directly, isolated, as that process.
        processHandler(r.activityInfo.processName).post(() -> {
            android.app.Application a = Boot.processApplication(r.activityInfo.applicationInfo, r.activityInfo.processName);
            if (a == null) { if (turns) finishReceiver(app.asBinder(), code, data, ex, false, 0); return; }
            Boot.asProcess(r.activityInfo.processName, a, () -> {
                int was = Sys.caller(r.activityInfo.applicationInfo.uid);
                try {
                    Class<?> cls = Class.forName(r.activityInfo.name, true, Boot.loader(r.activityInfo.processName, a.getClassLoader()));
                    BroadcastReceiver rec = (BroadcastReceiver) cls.getDeclaredConstructor().newInstance();
                    try {
                        Class<?> pr = Class.forName("android.content.BroadcastReceiver$PendingResult");
                        java.lang.reflect.Constructor<?> k = pr.getDeclaredConstructor(int.class, int.class, String.class, Bundle.class, boolean.class, boolean.class, IBinder.class, int.class, int.class);
                        k.setAccessible(true);
                        Object pending = k.newInstance(0, code, data, ex, turns, false, app.asBinder(), 0, 0);
                        java.lang.reflect.Method set = BroadcastReceiver.class.getDeclaredMethod("setPendingResult", pr);
                        set.setAccessible(true); set.invoke(rec, pending);
                    } catch (Throwable e) { }
                    rec.onReceive(a, j);
                    if (turns) { try { java.lang.reflect.Method fin = BroadcastReceiver.class.getDeclaredMethod("finish"); fin.setAccessible(true); fin.invoke(rec); } catch (Throwable e) { finishReceiver(app.asBinder(), code, data, ex, false, 0); } }
                } catch (Throwable e) {
                    Log.w("pocketdroid", "receiver " + r.activityInfo.packageName + "/" + r.activityInfo.name, e);
                    if (turns) finishReceiver(app.asBinder(), code, data, ex, false, 0);
                } finally { Sys.caller(was); }
            });
        });
    }
    /** A broadcast that goes from one to the next */
    private static class Turn { Intent i; int code, n; String data; Bundle ex; IIntentReceiver done; final ArrayList<Object> rest = new ArrayList<>(); IBinder who; }
    private final ArrayDeque<Turn> turns = new ArrayDeque<>();
    private static int urgent(Object o) { return o instanceof Rec ? ((Rec) o).f.getPriority() : ((ResolveInfo) o).priority; }
    private void step(Turn t) {
        while (t != null) {
            try {
                if (!t.rest.isEmpty()) {
                    Object o = t.rest.remove(0);
                    int n = ++t.n;
                    t.who = o instanceof Rec ? ((Rec) o).r.asBinder() : app.asBinder();
                    // one that never says that it is ready does not hold up the others for ever
                    Turn x = t;
                    new Handler(Sys.mainLooper()).postDelayed(() -> { synchronized (turns) { if (turns.peek() != x || x.n != n) return; x.n++; } step(x); }, 10000);
                    if (o instanceof Rec) app.scheduleRegisteredReceiver(((Rec) o).r, new Intent(t.i), t.code, t.data, t.ex, true, false, 0, PROC_TOP); else give((ResolveInfo) o, t.i, t.code, t.data, t.ex, true);
                    return;
                }
                t.who = null;
                if (t.done != null) app.scheduleRegisteredReceiver(t.done, new Intent(t.i), t.code, t.data, t.ex, false, false, 0, PROC_TOP);
            } catch (RemoteException e) { Log.w("pocketdroid", "broadcast", e); }
            synchronized (turns) { turns.poll(); t = turns.peek(); }
        }
    }
    public void finishReceiver(IBinder who, int code, String data, Bundle ex, boolean abort, int flags) {
        Turn t;
        synchronized (turns) {
            t = turns.peek();
            if (t == null || t.who != who) return;
            t.who = null; t.n++;
            t.code = code; t.data = data; t.ex = ex;
            if (abort && (t.i.getFlags() & Intent.FLAG_RECEIVER_NO_ABORT) == 0) t.rest.clear();
        }
        step(t);
    }

    /** Something has changed among the apps. */
    void news(String what, String pkg, boolean again) {
        if (app == null) return;
        Intent i = new Intent(what, android.net.Uri.fromParts("package", pkg, null)).putExtra(Intent.EXTRA_UID, Pm.UID + 1).putExtra(Intent.EXTRA_USER, 0).putExtra("android.intent.extra.user_handle", 0);
        if (again) i.putExtra(Intent.EXTRA_REPLACING, true);
        tell(i);
    }
    /** For everybody who has said in his manifest that he wants to know, too */
    void news(Intent i) { if (app != null) tell(i.addFlags(Intent.FLAG_RECEIVER_INCLUDE_BACKGROUND | Intent.FLAG_RECEIVER_REPLACE_PENDING)); }
    /** News from the system. */
    void tell(Intent i) { broadcastIntentWithFeature(null, null, i, null, null, 0, null, null, null, 0, null, false, false, 0); }

    // ---- services ----
    /** What a service answered to one kind of intent: it is asked once for each, as long as it lives. */
    static class Bind { Intent i; IBinder b; boolean asked, got, again, off; final ArrayList<Conn> conns = new ArrayList<>(); }
    static class Conn { IServiceConnection c; int flags, uid; }
    static class Svc extends Binder {
        ServiceInfo info; ComponentName n; boolean started, made; Service service; final java.util.concurrent.CountDownLatch making = new java.util.concurrent.CountDownLatch(1); int id, /* its notification while it is in the foreground, and as what it is there */ note, kind; final ArrayList<Bind> binds = new ArrayList<>();
        int conns() { int k = 0; for (Bind b : binds) k += b.conns.size(); return k; }
        boolean needed() { if (started) return true; for (Bind b : binds) for (Conn c : b.conns) if ((c.flags & Context.BIND_AUTO_CREATE) != 0) return true; return false; }
        Bind bind(Intent i) { for (Bind b : binds) if (b.i.filterEquals(i)) return b; Bind b = new Bind(); b.i = new Intent(i); binds.add(b); return b; }
    }
    /** What is to be said to those who are bound: after the lock is given back, for with an executor of its own the app hears it right here. */
    private static final class Say { final IServiceConnection c; /* c null: this one stops, when all have heard it */ Svc stop; final ComponentName n; final IBinder b; final boolean dead; Say(IServiceConnection c, ComponentName n, IBinder b, boolean dead) { this.c = c; this.n = n; this.b = b; this.dead = dead; } }
    private void say(List<Say> l) { for (Say s : l) try { if (s.c != null) s.c.connected(s.n, s.b, s.dead); else if (s.stop == null) { /* bound with no connection to tell */ } else if (s.stop.service != null) { Svc v = s.stop; processHandler(v.info.processName).post(() -> Boot.asProcess(v.info.processName, v.service.getApplication(), () -> { try { v.service.onDestroy(); } catch (Throwable e) { Log.w("pocketdroid", "onDestroy " + v.n, e); } })); } else app.scheduleStopService(s.stop); } catch (RemoteException e) { } }
    /** Those that run, and those that somebody waits for although nothing may start them. All that changes them has the lock of `svcs`: messages to the app wait for its queue, and
     *  a service must not be there twice, or be asked before it is made. */
    final HashMap<ComponentName, Svc> svcs = new HashMap<>(), idle = new HashMap<>();
    private ServiceInfo find(Intent i, String type) { List<ResolveInfo> l = Pm.get().services(i, type, 0x80); return l.isEmpty() ? null : l.get(0).serviceInfo; }
    private Svc svc(ServiceInfo s) throws RemoteException {
        ComponentName n = new ComponentName(s.packageName, s.name);
        Svc v; boolean mine;
        synchronized (svcs) {
            v = svcs.get(n); mine = v == null;
            if (mine) { v = idle.remove(n); if (v != null) v.made = false; if (v == null) { v = new Svc(); v.info = s; v.n = n; } svcs.put(n, v); }
        }
        if (!mine) { boolean done = false; try { done = Boot.awaitProcessFree(v.making, 5); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } if (!v.made) Log.w("pocketdroid", "service " + n.flattenToShortString() + (done ? " could not be made" : " was still being made after 5 s")); return v.made ? v : null; }
        // Making it can make another package's Application, which may start its own services: the svcs lock
        // must not be held here, or that thread waits for svcs while this one waits for the Application.
        try {
            // Play before checkin has android-id 0 and its first hygiene
            // (uploadDeviceConfig, selfUpdate) is refused for good; on a phone
            // the setup wizard checked in before Play first ran. Until the
            // checkin token is there, a service of Play that somebody else
            // binds to is not made yet: the caller hears no, and the boot news
            // after checkin starts Play with an id. Play in front is the
            // user's own doing and is never held back.
            if (GApps.PLAY.equals(s.packageName) && !GApps.PLAY.equals(Pm.get().app.packageName)
                    && new java.io.File("/data/user/0/" + GApps.GMS + "/files/checkin_id_token").length() == 0) {
                Log.i("pocketdroid", "service of Play waits for checkin: " + n.flattenToShortString());
                synchronized (svcs) { svcs.remove(n); }
                return null;
            }
            if (!Boot.creating(s.packageName)) Boot.beside(s.applicationInfo);
            if (Pm.main(s.processName)) app.scheduleCreateService(v, s, compat(), PROC_TOP);
            else if (!createHere(v, s)) { synchronized (svcs) { svcs.remove(n); } return null; }
            synchronized (svcs) { for (Bind b : v.binds) ask(v, b, false); }
            v.made = true;
            return v;
        } finally { v.making.countDown(); }
    }
    /** A service of another process, made in this one. It may expect the Application or context of its own process;
     * if it falls over being made, that is its failure, not the app in front's. */
    private boolean createHere(Svc v, ServiceInfo s) {
        if (Boot.creating(s.packageName)) return false;
        // ActivityThread makes every service on the main thread; one made on a binder thread has no Looper for its Handler.
        if (android.os.Looper.myLooper() == null) {
            boolean[] done = new boolean[1];
            java.util.concurrent.CountDownLatch wait = new java.util.concurrent.CountDownLatch(1);
            processHandler(s.processName).post(() -> { done[0] = createHere(v, s); wait.countDown(); });
            try { Boot.awaitProcessFree(wait, 3600); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
            return done[0];
        }
        try {
            android.app.Application a = Boot.processApplication(s.applicationInfo, s.processName);
            if (a == null) return false;
            Object k = Boot.thread.getPackageInfoNoCheck(s.applicationInfo, compat());
            Class<?> x = Class.forName("android.app.ContextImpl");
            java.lang.reflect.Method m = x.getDeclaredMethod("createAppContext", ActivityThread.class, k.getClass()), o = x.getDeclaredMethod("setOuterContext", android.content.Context.class);
            m.setAccessible(true); o.setAccessible(true);
            android.content.Context c = Boot.withLoader((android.content.Context) m.invoke(null, Boot.thread, k), Boot.loader(s.processName, a.getClassLoader()));
            o.invoke(c, a);
            java.lang.reflect.Method factory = k.getClass().getDeclaredMethod("getAppFactory");
            factory.setAccessible(true);
            Object fac = factory.invoke(k);
            ClassLoader mainCl = (ClassLoader) k.getClass().getMethod("getClassLoader").invoke(k);
            ClassLoader svcCl = Boot.loader(s.processName, mainCl);
            // as with its Application: the factory is of the main loader and may
            // ignore the loader it is handed, which puts the service back in the
            // main process's classes and its graph singleton
            Service svc = svcCl != mainCl
                ? (Service) Class.forName(s.name, true, svcCl).getDeclaredConstructor().newInstance()
                : (Service) fac.getClass().getMethod("instantiateService", ClassLoader.class, String.class, Intent.class).invoke(fac, svcCl, s.name, null);
            java.lang.reflect.Method attach = Service.class.getDeclaredMethod("attach", android.content.Context.class, ActivityThread.class, String.class, IBinder.class, android.app.Application.class, Object.class);
            attach.setAccessible(true);
            // attach may read the process name, as the Application's did
            Boot.asProcess(s.processName, a, () -> { try { attach.invoke(svc, c, Boot.thread, s.name, v, a, this); } catch (Throwable e) { throw new RuntimeException(e); } });
            java.lang.reflect.Field f = ActivityThread.class.getDeclaredField("mServices");
            f.setAccessible(true);
            ((java.util.Map) f.get(Boot.thread)).put(v, svc);
            v.service = svc;
            try { Boot.asProcess(s.processName, a, svc::onCreate); } catch (Throwable e) { ((java.util.Map) f.get(Boot.thread)).remove(v); v.service = null; throw e; }
            return true;
        } catch (Throwable e) { said("service of another process could not be made here", v.n, s.processName); Log.w("pocketdroid", "service " + v.n.flattenToShortString(), e); return false; }
    }
    private void ask(Svc s, Bind b, boolean again) throws RemoteException {
        if (b.asked && !again || b.conns.isEmpty()) return; b.asked = true; b.off = b.again = false;
        if (s.service == null) { app.scheduleBindService(s, b.i, again, PROC_TOP); return; }
        // a service made here for another process: bind it here too, as that process, or it
        // would see the Application and process name of the app in front
        android.app.Service made = s.service;
        processHandler(s.info.processName).post(() -> Boot.asProcess(s.info.processName, made.getApplication(), () -> {
            try { IBinder o; if (again) { made.onRebind(b.i); o = b.b; } else o = made.onBind(b.i); publishService(s, b.i, o); }
            catch (Throwable e) { Log.w("pocketdroid", "onBind " + s.n, e); }
        }));
    }
    /**
     * There is one process. A service that an app wants to have in another one (push, crash reports) works for itself there, and nobody
     * in this one sees whether it does: it is not started. Whoever binds to it wants to talk to it, though, and gets it here.
     */
    private final HashMap<ComponentName, Intent> put = new HashMap<>();
    private final java.util.HashSet<String> said = new java.util.HashSet<>();
    private void said(String what, ComponentName n, String proc) { if (said.add(what + " " + n.flattenToShortString() + " in " + proc)) Log.i("pocketdroid", what + ": " + n.flattenToShortString() + " in " + proc); }
    public ComponentName startService(IApplicationThread c, Intent i, String type, boolean fg, String pkg, String feat, int user) {
        try {
            ServiceInfo x = find(i, type);
            if (x == null) return null;
            ComponentName n = new ComponentName(x.packageName, x.name);
            // A core package has no process of its own here: its Application and providers already run beside the app, so its
            // services must run here too, or callers retry a start that was answered but dropped. Other apps keep the old
            // rule for a second process: it is not started until somebody binds to it.
            boolean ours = GApps.core(x.packageName);
            synchronized (svcs) { if (!Pm.main(x.processName) && !ours && !svcs.containsKey(n)) { said("service of another process not started here", n, x.processName); put.put(n, new Intent(i)); return n; } }
            Svc s = svc(x);
            if (s == null) { synchronized (svcs) { put.put(n, new Intent(i)); } return n; }
            synchronized (svcs) {
                s.started = true;
                int id = ++s.id;
                if (s.service != null) {
                    Intent j = new Intent(i);
                    android.app.Service made = s.service;
                    processHandler(s.info.processName).post(() -> Boot.asProcess(s.info.processName, made.getApplication(), () -> {
                        try { made.onStartCommand(j, 0, id); } catch (Throwable e) { Log.w("pocketdroid", "onStartCommand " + s.n, e); }
                    }));
                } else {
                    ArrayList<ServiceStartArgs> a = new ArrayList<>();
                    a.add(new ServiceStartArgs(false, id, 0, new Intent(i)));
                    app.scheduleServiceArgs(s, new ParceledListSlice<>(a));
                }
                return s.n;
            }
        } catch (RemoteException e) { return null; }
    }
    /** Starts that arrived while their Application was still being made, once it is ready. */
    void replay(String pkg) {
        java.util.ArrayList<Intent> again = new java.util.ArrayList<>();
        synchronized (svcs) { for (java.util.Iterator<java.util.Map.Entry<ComponentName, Intent>> it = put.entrySet().iterator(); it.hasNext();) { java.util.Map.Entry<ComponentName, Intent> e = it.next(); if (e.getKey().getPackageName().equals(pkg)) { again.add(e.getValue()); it.remove(); } } }
        // not here: making this Application may be inside making one of those services,
        // and starting it again would wait for itself
        new Handler(Sys.mainLooper()).post(() -> { for (Intent i : again) startService(app, i, null, false, pkg, null, 0); });
    }
    private void drop(Svc s, List<Say> l) {
        if (s.needed() || svcs.remove(s.n) == null) return;
        if (s.note != 0) Notes.remove(null, s.note, true);
        for (Bind b : s.binds) for (Conn k : b.conns) l.add(new Say(k.c, s.n, null, true));
        Say x = new Say(null, s.n, null, true); x.stop = s; l.add(x);
    }
    /** A service that somebody sees, by its notification. Without an id it goes back to being an ordinary one. */
    public void setServiceForeground(ComponentName n, IBinder t, int id, Notification x, int flags, int kind) {
        Svc s; int was;
        synchronized (svcs) {
            s = svcs.get(n);
            if (s == null || s != t) return;
            was = s.note;
            if (id != 0) {
                if (x == null) throw new IllegalArgumentException("null notification");
                if (Pm.get().app.applicationInfo.targetSdkVersion >= 28 && Pm.get().perm("android.permission.FOREGROUND_SERVICE", n.getPackageName()) != 0) throw new SecurityException("Permission Denial: startForeground from pid=" + android.os.Process.myPid() + ", uid=" + Pm.UID + " requires android.permission.FOREGROUND_SERVICE");
                int may = s.info.getForegroundServiceType();
                if (kind != -1 && (kind & may) != kind) throw new IllegalArgumentException(String.format("foregroundServiceType 0x%08X is not a subset of foregroundServiceType attribute 0x%08X in service element of manifest file", kind, may));
                s.kind = kind == -1 ? may : kind;
            } else s.kind = 0;
            s.note = id;
        }
        if (was != 0 && was != id) { if (id != 0 || (flags & android.app.Service.STOP_FOREGROUND_REMOVE) != 0) Notes.remove(null, was, true); else Notes.release(was); }
        if (id != 0) Notes.put(n.getPackageName(), n.getPackageName(), null, id, x, Notification.FLAG_FOREGROUND_SERVICE);
    }
    public int getForegroundServiceType(ComponentName n, IBinder t) { synchronized (svcs) { Svc s = svcs.get(n); return s == null ? 0 : s.kind; } }
    public int stopService(IApplicationThread c, Intent i, String type, int user) {
        ArrayList<Say> l = new ArrayList<>(); int n = 0;
        for (ResolveInfo r : Pm.get().services(i, type, 0)) synchronized (svcs) { ComponentName c1 = new ComponentName(r.serviceInfo.packageName, r.serviceInfo.name); put.remove(c1); Svc s = svcs.get(c1); if (s != null) { s.started = false; drop(s, l); n = 1; break; } }
        say(l);
        return n;
    }
    public boolean stopServiceToken(ComponentName n, IBinder t, int id) { ArrayList<Say> l = new ArrayList<>(); synchronized (svcs) { Svc s = svcs.get(n); if (s == null || id >= 0 && id != s.id) return false; s.started = false; drop(s, l); } say(l); return true; }
    public int bindIsolatedService(IApplicationThread c, IBinder token, Intent i, String type, IServiceConnection conn, int flags, String inst, String pkg, int user) {
        try {
            ServiceInfo x = find(i, type);
            if (x == null) return 0;
            ComponentName n = new ComponentName(x.packageName, x.name);
            Say said = null;
            Svc s; Bind b; Intent was;
            synchronized (svcs) { s = svcs.get(n); was = put.remove(n); }
            if (was != null && s == null && (flags & Context.BIND_AUTO_CREATE) == 0) { if (svc(x) != null) startService(c, was, type, false, pkg, null, user); synchronized (svcs) { s = svcs.get(n); } }
            if (s == null && (flags & Context.BIND_AUTO_CREATE) == 0) synchronized (svcs) { s = idle.get(n); if (s == null) { s = new Svc(); s.info = x; s.n = n; idle.put(n, s); } }
            if (s == null) { if (!Pm.main(x.processName)) said("service of a second process runs in this one", n, x.processName); s = svc(x); if (s == null) return 0; }
            synchronized (svcs) {
            b = s.bind(i);
            Conn k = new Conn(); k.c = conn; k.flags = flags; k.uid = Pm.get().getPackageUid(pkg, 0, 0); if (k.uid < 0) k.uid = Pm.get().app.applicationInfo.uid;
            b.conns.add(k);
            if (!svcs.containsKey(n)) return 1;
            if (b.got) { said = new Say(conn, s.n, asCaller(s, b.b, k.uid), false); }
            else ask(s, b, false);
            }
            if (said != null) { say(java.util.Collections.singletonList(said)); synchronized (svcs) { if (b.again && b.conns.size() == 1) {
                // the client hears it is connected on the main thread; onRebind must
                // not overtake that, so it waits behind the main queue once
                Svc ss = s; Bind bb = b;
                new Handler(Sys.mainLooper()).post(() -> { try { ask(ss, bb, true); } catch (RemoteException e) { } });
            } } }
            return 1;
        } catch (RemoteException e) { return 0; }
    }
    public int bindService(IApplicationThread c, IBinder token, Intent i, String type, IServiceConnection conn, int flags, String pkg, int user) { return bindIsolatedService(c, token, i, type, conn, flags, null, pkg, user); }
    /** A binder of a core service, seen by one client. On a phone the call crosses
     *  into the service's process and Binder.getCallingUid() is the client's uid;
     *  here the call stays on the client's thread, whose identity is whatever that
     *  thread last wore, so the registrar of Google services saw the home screen's
     *  uid and refused its own package. The wrapper wears the client's uid for the
     *  length of each call and puts back what was there. queryLocalInterface
     *  answers null so an AIDL Stub makes its transact proxy instead of taking the
     *  local object and calling it without this wrapper. */
    private static IBinder asCaller(Svc s, IBinder o, int uid) {
        if (o == null || !GApps.core(s.info.packageName)) return o;
        java.util.LinkedHashSet<Class<?>> ifs = new java.util.LinkedHashSet<>();
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass())
            for (Class<?> i : c.getInterfaces()) collect(i, ifs);
        ifs.add(IBinder.class);
        if (o instanceof android.os.IInterface) ifs.add(android.os.IInterface.class);
        ClassLoader cl = o.getClass().getClassLoader();
        if (cl == null) cl = Am.class.getClassLoader();
        try {
            return (IBinder) java.lang.reflect.Proxy.newProxyInstance(cl, ifs.toArray(new Class<?>[0]), (proxy, method, args) -> {
                if (method.getName().equals("queryLocalInterface")) return null;
                // a system service calling in its own name (the account manager
                // asking an authenticator) is the system, not the app that
                // asked it first: AbstractAccountAuthenticator only answers
                // a caller with ACCOUNT_MANAGER, which the system has
                if (Binder.getCallingUid() == 1000 && uid != 1000) return method.invoke(o, args);
                int was = Sys.caller(uid);
                try { return method.invoke(o, args); }
                catch (java.lang.reflect.InvocationTargetException e) { throw e.getCause(); }
                finally { Sys.caller(was); }
            });
        } catch (Throwable e) { Log.w("pocketdroid", "binder of " + s.n, e); return o; }
    }
    private static void collect(Class<?> i, java.util.Set<Class<?>> out) {
        if (!out.add(i)) return;
        for (Class<?> p : i.getInterfaces()) collect(p, out);
    }

    public void publishService(IBinder t, Intent i, IBinder o) { ArrayList<Say> l = new ArrayList<>(); synchronized (svcs) { Svc s = (Svc) t; Bind b = s.bind(i); b.b = o; b.got = true; for (Conn k : b.conns) l.add(new Say(k.c, s.n, asCaller(s, o, k.uid), false)); } say(l); }
    public boolean unbindService(IServiceConnection c) {
        boolean any = false;
        ArrayList<Say> l = new ArrayList<>();
        synchronized (svcs) {
        for (HashMap<ComponentName, Svc> m : new HashMap[] { svcs, idle }) for (Svc s : new ArrayList<>(m.values())) {
            boolean hit = false;
            for (Bind b : s.binds) {
                int n = b.conns.size();
                for (int i = n - 1; i >= 0; i--) { IServiceConnection k = b.conns.get(i).c; if (k != null && c != null && k.asBinder() == c.asBinder()) b.conns.remove(i); }
                if (b.conns.size() == n) continue;
                hit = true;
                if (b.conns.isEmpty() && b.asked && !b.off && m == svcs) { b.off = true; b.again = false; if (s.service != null) { Svc v = s; Bind bb = b; processHandler(v.info.processName).post(() -> Boot.asProcess(v.info.processName, v.service.getApplication(), () -> { boolean again2 = false; try { again2 = v.service.onUnbind(bb.i); } catch (Throwable e) { Log.w("pocketdroid", "onUnbind " + v.n, e); } unbindFinished(v, bb.i, again2); })); } else try { app.scheduleUnbindService(s, b.i); } catch (RemoteException e) { } }
            }
            if (!hit) continue;
            any = true;
            if (m == svcs) drop(s, l); else if (s.conns() == 0) idle.remove(s.n);
        }
        }
        say(l);
        return any;
    }
    /** The service wants to hear when somebody binds to it again; maybe somebody has done so meanwhile. */
    public void unbindFinished(IBinder t, Intent i, boolean again) { synchronized (svcs) { Svc s = (Svc) t; Bind b = s.bind(i); b.again = again; if (again && !b.conns.isEmpty() && svcs.get(s.n) == s) try { ask(s, b, true); } catch (RemoteException e) { } } }
    public IBinder peekService(Intent i, String type, String pkg) { for (ResolveInfo r : Pm.get().services(i, type, 0)) synchronized (svcs) { Svc s = svcs.get(new ComponentName(r.serviceInfo.packageName, r.serviceInfo.name)); if (s != null) for (Bind b : s.binds) if (b.got && b.i.filterEquals(i)) { int uid = Pm.get().getPackageUid(pkg, 0, 0); return asCaller(s, b.b, uid < 0 ? Pm.get().app.applicationInfo.uid : uid); } } return null; }
    public List<ActivityManager.RunningServiceInfo> getServices(int max, int flags) {
        ArrayList<ActivityManager.RunningServiceInfo> l = new ArrayList<>();
        synchronized (svcs) { for (Svc s : svcs.values()) { if (l.size() >= max) break; ActivityManager.RunningServiceInfo r = new ActivityManager.RunningServiceInfo(); r.service = s.n; r.foreground = s.note != 0; r.process = s.info.processName; r.pid = android.os.Process.myPid(); r.uid = s.info.applicationInfo.uid; r.started = s.started; r.clientCount = s.conns(); l.add(r); } }
        return l;
    }

    // ---- providers ----
    public ContentProviderHolder getContentProvider(IApplicationThread c, String pkg, String auth, int user, boolean stable) {
        if ("settings".equals(auth)) {
            ProviderInfo p = new ProviderInfo(); p.authority = auth; p.name = "Settings"; p.packageName = "android"; p.applicationInfo = new ApplicationInfo(); p.applicationInfo.packageName = "android"; p.applicationInfo.uid = 1000;
            ContentProviderHolder h = new ContentProviderHolder(p);
            h.provider = Settings.get(); h.noReleaseNeeded = true;
            return h;
        }
        ProviderInfo p = Pm.get().resolveContentProvider(auth, 0x80, 0);
        if (p == null) return null;
        ContentProviderHolder h = new ContentProviderHolder(p);
        if (Store.ours(p.name)) h.provider = Store.provider(auth);
        else if (!p.packageName.equals(Pm.get().app.packageName)) h.provider = provider(p);
        h.noReleaseNeeded = true;
        return h;
    }
    private final java.util.concurrent.ConcurrentHashMap<String, android.content.IContentProvider> providers = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentHashMap<String, Object> providerLocks = new java.util.concurrent.ConcurrentHashMap<>();
    /** A provider of another package (Google services) made in this process, once. Only its own authority waits while
     * it is made: one provider's onCreate must not hold every other provider, and the main thread with them. */
    private android.content.IContentProvider provider(ProviderInfo p) {
        android.content.IContentProvider made = providers.get(p.authority);
        if (made != null) return made;
        synchronized (providerLocks.computeIfAbsent(p.authority, k -> new Object())) {
            made = providers.get(p.authority);
            if (made != null) return made;
            try {
                android.app.Application a = Boot.processApplication(p.applicationInfo, p.processName);
                if (a == null) return null;
                Class<?> cls = Class.forName(p.name, true, Boot.loader(p.processName, a.getClassLoader()));
                android.content.ContentProvider cp = (android.content.ContentProvider) cls.getDeclaredConstructor().newInstance();
                Boot.asProcess(p.processName, a, () -> cp.attachInfo(a, p));
                made = wrap(cp.getIContentProvider(), p);
                if (made != null) providers.put(p.authority, made);
                return made;
            } catch (Throwable e) { Log.w("pocketdroid", "provider " + p.authority, e); return null; }
        }
    }
    /** A core provider asked by core code that runs beside the app in front: on a phone the
     *  caller is that core package's own uid (phenotype and gservices check it). An ordinary
     *  app in front keeps its own uid. */
    private android.content.IContentProvider wrap(android.content.IContentProvider real, ProviderInfo p) {
        if (real == null || !GApps.core(p.packageName)) return real;
        int uid = p.applicationInfo.uid;
        return (android.content.IContentProvider) java.lang.reflect.Proxy.newProxyInstance(real.getClass().getClassLoader(), new Class<?>[] { android.content.IContentProvider.class }, (proxy, method, args) -> {
            boolean core = Pm.get().home() || GApps.core(Pm.get().app.packageName);
            int was = core ? Sys.caller(uid) : -1;
            try { return method.invoke(real, args); }
            catch (java.lang.reflect.InvocationTargetException e) { throw e.getCause(); }
            finally { if (core) Sys.caller(was); }
        });
    }
    /** The resolver asks here for providers that are not in use yet. */
    public String getProviderMimeType(android.net.Uri u, int user) { try (ContentProviderClient c = Boot.thread.getApplication().getContentResolver().acquireContentProviderClient(u)) { return c == null ? null : c.getType(u); } catch (RemoteException e) { return null; } }
    public void getProviderMimeTypeAsync(android.net.Uri u, int user, RemoteCallback cb) { Bundle b = new Bundle(); b.putString("result", getProviderMimeType(u, user)); cb.sendResult(b); }

    // ---- pending intents ----
    static class Pending extends IIntentSender.Stub {
        int type, code, flags, uid; Intent[] is; IBinder token; String pkg; boolean dead;
        public void send(int rc, Intent fill, String t, IBinder wl, IIntentReceiver done, String perm, Bundle opts) { fire(rc, fill, null, 0, null, 0, 0, opts); if (done != null) try { done.performReceive(is[is.length - 1], 0, null, null, false, false, 0); } catch (RemoteException e) { } }
        int fire(int rc, Intent fill, IBinder to, int req, String who, int mask, int vals, Bundle opts) {
            Am am = get();
            // one that works once is used up now, not when it has arrived: somebody else may send it meanwhile
            synchronized (am.pend) { if (dead) return -96; if ((flags & PendingIntent.FLAG_ONE_SHOT) != 0) { dead = true; am.pend.remove(this); } }
            Intent i = new Intent(is[is.length - 1]);
            if (fill != null && (flags & PendingIntent.FLAG_IMMUTABLE) == 0) i.fillIn(fill, 0);
            switch (type) {
                case ActivityManager.INTENT_SENDER_ACTIVITY: Atm.get().start(i, null, to, req, who, null); break;
                case ActivityManager.INTENT_SENDER_BROADCAST: am.broadcastIntentWithFeature(am.app, null, i, i.getType(), null, rc, null, null, null, 0, null, false, false, 0); break;
                case ActivityManager.INTENT_SENDER_SERVICE: case ActivityManager.INTENT_SENDER_FOREGROUND_SERVICE: am.startService(am.app, i, i.getType(), false, pkg, null, 0); break;
            }
            return 0;
        }
    }
    final ArrayList<Pending> pend = new ArrayList<>();
    public IIntentSender getIntentSenderWithFeature(int type, String pkg, String feat, IBinder token, String who, int code, Intent[] is, String[] types, int flags, Bundle opts, int user) { synchronized (pend) {
        for (Pending p : pend) if (!p.dead && p.type == type && p.code == code && java.util.Objects.equals(p.pkg, pkg) && p.is[0].filterEquals(is[0])) {
            if ((flags & PendingIntent.FLAG_CANCEL_CURRENT) != 0) { p.dead = true; pend.remove(p); break; }
            if ((flags & PendingIntent.FLAG_UPDATE_CURRENT) != 0) p.is = is;
            return p;
        }
        if ((flags & PendingIntent.FLAG_NO_CREATE) != 0) return null;
        Pending p = new Pending(); p.type = type; p.code = code; p.is = is; p.flags = flags; p.token = token; p.pkg = pkg; p.uid = Pm.get().getPackageUid(pkg, 0, 0); if (p.uid < 0) p.uid = Pm.UID;
        pend.add(p);
        return p;
    } }
    public IIntentSender getIntentSender(int type, String pkg, IBinder token, String who, int code, Intent[] is, String[] types, int flags, Bundle opts, int user) { return getIntentSenderWithFeature(type, pkg, null, token, who, code, is, types, flags, opts, user); }
    public void cancelIntentSender(IIntentSender s) { synchronized (pend) { ((Pending) s).dead = true; pend.remove(s); } }
    public int sendIntentSender(IIntentSender s, IBinder wl, int code, Intent i, String type, IIntentReceiver done, String perm, Bundle opts) { int r = ((Pending) s).fire(code, i, null, 0, null, 0, 0, opts); if (done != null) try { done.performReceive(((Pending) s).is[0], code, null, null, false, false, 0); } catch (RemoteException e) { } return r; }
    public String getPackageForIntentSender(IIntentSender s) { return ((Pending) s).pkg; }
    public int getUidForIntentSender(IIntentSender s) { return ((Pending) s).uid; }
    public boolean isIntentSenderAnActivity(IIntentSender s) { return ((Pending) s).type == 2; }

    // ---- questions about the system ----
    public Configuration getConfiguration() { return new Configuration(Boot.config()); }
    public UserInfo getCurrentUser() { return new UserInfo(0, "Owner", UserInfo.FLAG_PRIMARY | UserInfo.FLAG_ADMIN); }
    public int handleIncomingUser(int pid, int uid, int user, boolean all, boolean full, String n, String pkg) { return user; }
    public boolean isUserRunning(int u, int f) { return true; }
    public int checkPermission(String p, int pid, int uid) { return Pm.get().checkUidPermission(p, uid); }
    public int checkPermissionWithToken(String p, int pid, int uid, IBinder t) { return checkPermission(p, pid, uid); }
    public int checkUriPermission(android.net.Uri u, int pid, int uid, int mode, int user, IBinder t) { return 0; }
    public void getMemoryInfo(ActivityManager.MemoryInfo m) { m.totalMem = android.os.Process.getTotalMemory(); m.availMem = android.os.Process.getFreeMemory(); m.threshold = 32 << 20; m.lowMemory = false; }
    private ActivityManager.RunningAppProcessInfo proc(String name, int pid) {
        String pkg = name.split(":")[0];
        ActivityManager.RunningAppProcessInfo i = new ActivityManager.RunningAppProcessInfo(name, pid, new String[] { pkg });
        int uid = GApps.uid(pkg);
        i.uid = uid > 0 ? uid : Pm.get().app.applicationInfo.uid;
        i.importance = 100; i.processState = PROC_TOP; return i;
    }
    // One process wears the others in turn, so the list is those processes and
    // the one being worn carries this pid: Play chooses its graph (main,
    // download, instant, recovery) by the name it finds for its own pid here,
    // and with only the foreground process listed its download service got the
    // main graph and cast it to the download one.
    public List<ActivityManager.RunningAppProcessInfo> getRunningAppProcesses() {
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
        String worn = Boot.currentProcess();
        if (worn != null) names.add(worn);
        names.add(Pm.get().app.applicationInfo.processName);
        names.addAll(Boot.processes());
        ArrayList<ActivityManager.RunningAppProcessInfo> r = new ArrayList<>();
        int pid = android.os.Process.myPid();
        for (String n : names) r.add(proc(n, r.isEmpty() ? pid : pid + r.size()));
        return r;
    }
    public void getMyMemoryState(ActivityManager.RunningAppProcessInfo i) { i.pid = android.os.Process.myPid(); i.uid = Pm.get().app.applicationInfo.uid; i.importance = 100; i.lastTrimLevel = 0; }
    public Debug.MemoryInfo[] getProcessMemoryInfo(int[] pids) { Debug.MemoryInfo[] r = new Debug.MemoryInfo[pids.length]; for (int i = 0; i < r.length; i++) { r[i] = new Debug.MemoryInfo(); Debug.getMemoryInfo(r[i]); } return r; }
    public List<ActivityManager.RunningTaskInfo> getTasks(int max) { return Atm.get().getTasks(max); }
    public int getUidProcessState(int uid, String pkg) { return PROC_TOP; }
    public int getPackageProcessState(String p, String q) { return PROC_TOP; }
    public boolean isUidActive(int uid, String pkg) { return true; }
    public void handleApplicationCrash(IBinder a, ApplicationErrorReport.ParcelableCrashInfo c) { Atm.get().crashed = true; Log.e("pocketdroid", "app crashed: " + c.exceptionClassName + ": " + c.exceptionMessage + "\n" + c.stackTrace); Sys.host("crash " + c.exceptionClassName + ": " + c.exceptionMessage); }
    public boolean handleApplicationWtf(IBinder a, String tag, boolean sys, ApplicationErrorReport.ParcelableCrashInfo c, int pid) { Log.e("pocketdroid", "wtf " + tag + ": " + c.exceptionMessage); return false; }
    /**
     * Why did this app end the last times? Many ask that (WorkManager, libraries that report crashes, readers that will not open a book again on which they fell). Somebody went home or to another app: the system
     * ended it, and not because of anything it did (a phone says the same when too many are in the background). What it takes, and when that was, is written down anyway when an app is left (Atm.gone); a crash leaves a file of its own (fell). A process
     * that was killed from outside, or fell in native code, leaves nothing.
     */
    public ParceledListSlice getHistoricalProcessExitReasons(String p, int pid, int max, int user) {
        ArrayList<ApplicationExitInfo> l = new ArrayList<>();
        android.content.pm.ApplicationInfo me = Pm.get().getApplicationInfo(Pm.get().app.packageName, 0, 0);
        if (p == null || p.equals(me.packageName)) for (String e : new String[] { ".ram", ".end" }) {
            java.io.File f = new java.io.File(Apps.DIR, Apps.key(Boot.file) + e);
            if (!f.exists()) continue;
            ApplicationExitInfo x = new ApplicationExitInfo();
            boolean fell = e.equals(".end");
            x.setPid(android.os.Process.myPid()); x.setRealUid(me.uid); x.setPackageUid(me.uid); x.setDefiningUid(me.uid); x.setPackageName(me.packageName); x.setProcessName(me.processName);
            x.setReason(fell ? ApplicationExitInfo.REASON_CRASH : ApplicationExitInfo.REASON_OTHER); x.setImportance(fell ? ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND : ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED); x.setTimestamp(f.lastModified());
            try { String t = Apps.read(f); if (fell) x.setDescription(t); else x.setRss(Long.parseLong(t.trim())); } catch (java.io.IOException | NumberFormatException n) { }
            l.add(x);
        }
        l.sort((a, b) -> Long.compare(b.getTimestamp(), a.getTimestamp()));
        return new ParceledListSlice<>(max > 0 && l.size() > max ? new ArrayList<>(l.subList(0, max)) : l);
    }
    static void fell(String why) { Apps.write(new java.io.File(Apps.DIR, Apps.key(Boot.file) + ".end"), (why.length() > 200 ? why.substring(0, 200) : why).getBytes()); }
    public ParceledListSlice getRecentTasks(int m, int f, int u) { return new ParceledListSlice<>(new ArrayList<ActivityManager.RecentTaskInfo>()); }
    // the pre-10 entry points still used by libraries
    public int startActivity(IApplicationThread c, String pkg, Intent i, String type, IBinder to, String who, int req, int flags, ProfilerInfo pi, Bundle o) { return Atm.get().start(i, type, to, req, who, null); }
    public boolean finishActivity(IBinder t, int code, Intent data, int task) { return Atm.get().finishActivity(t, code, data, task); }
    public void setRequestedOrientation(IBinder t, int o) { }
    public int getTaskForActivity(IBinder t, boolean root) { return 1; }
    public boolean moveActivityTaskToBack(IBinder t, boolean n) { Sys.host("home"); return true; }
}
