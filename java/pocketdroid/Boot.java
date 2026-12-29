package pocketdroid;

import android.app.ActivityThread;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.os.Looper;
import android.telephony.TelephonyFrameworkInitializer;
import android.util.DisplayMetrics;
import java.util.Locale;

import static pocketdroid.Sys.tr;

/** Takes the place of init, zygote and system_server. */
public final class Boot {
    static ActivityThread thread;
    /** The APK that runs, and what it was asked to do. */
    static String file, intent = "";

    /** @param arg path of the APK to run and maybe an intent for it, or "" for the home screen */
    public static void main(String arg) throws Throwable {
        Sys.mainThread = Thread.currentThread(); Sys.main = Looper.getMainLooper();
        android.os.Environment.initForCurrentUser();
        dalvik.system.RuntimeHooks.setTimeZoneIdSupplier(() -> android.os.SystemProperties.get("persist.sys.timezone"));
        ActivityThread.initializeMainlineModules();
        // which endings belong to which types: the table is made when somebody asks
        libcore.content.type.MimeMap.setDefaultSupplier(android.content.type.DefaultMimeMapFactory::create);
        Looper.prepareMainLooper();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            // One process holds the whole device here: the foreground app, the
            // services beside it and programs from app_process. On a phone a
            // crash ends that app's process only, so here only a crash of the
            // main thread ends the device. A background, binder or
            // app_process thread that falls over is logged and that thread
            // ends; the device and the app in front stay.
            if (t != Sys.mainLooper().getThread()) {
                try {
                    java.io.StringWriter all = new java.io.StringWriter();
                    e.printStackTrace(new java.io.PrintWriter(all, true));
                    android.util.Log.e("AndroidRuntime", "uncaught in thread \"" + t.getName() + "\" (device stays):\n" + all);
                } catch (Throwable x) { }
                return;
            }
            // as on a phone, the app ends even if nobody can say why: there may be no memory left for that, or an exception cannot be printed
            try {
                // like RuntimeInit.LoggingHandler, but with what Log.getStackTraceString leaves out (UnknownHostException)
                java.io.StringWriter all = new java.io.StringWriter();
                e.printStackTrace(new java.io.PrintWriter(all, true));
                android.util.Log.e("AndroidRuntime", "FATAL EXCEPTION: " + t.getName() + "\n" + all);
            } catch (Throwable x) { }
            try { Am.fell(e.getClass().getName()); } catch (Throwable x) { }
            if (Atm.get().returning) try {
                android.util.Log.w("pocketdroid", "it fell while it was brought back, so it opens anew");
                Atm.get().crashed = true; // nothing is kept of this
                Sys.host("open " + file);
                return;
            } finally { Runtime.getRuntime().halt(10); }
            try {
                Throwable c = e;
                for (int i = 0; i < 100 && c.getCause() != null && c.getCause() != c; i++) c = c.getCause();
                Probe.crashed(c.toString());
                Sys.host("crash " + c + (c.getStackTrace().length > 0 ? " at " + c.getStackTrace()[0] : ""));
            } catch (Throwable x) { Sys.host("crash " + e.getClass().getName()); } finally { Runtime.getRuntime().halt(10); }
        });
        int sp = arg.indexOf(' ');
        if (sp > 0) { intent = arg.substring(sp + 1); arg = arg.substring(0, sp); }
        file = arg.isEmpty() ? "/system/app/home.apk" : arg;
        // an archive is unpacked while the home screen is there, then the app opens
        if (Bundles.named(file)) { Bundles.wanted = file; file = "/system/app/home.apk"; intent = ""; }
        String why = Apps.arrive(file);
        if (why != null) { Sys.host("toast 6000 " + why); file = "/system/app/home.apk"; intent = ""; }
        Setelan.start();
        String gone = open();
        if (gone != null) { Sys.host("toast 9000 " + gone); intent = ""; }
        Setelan.begin();
        Am.get();
        Wm.get().bars();
        java.lang.reflect.Constructor<ActivityThread> k = ActivityThread.class.getDeclaredConstructor();
        k.setAccessible(true);
        thread = k.newInstance();
        java.lang.reflect.Method m = ActivityThread.class.getDeclaredMethod("attach", boolean.class, long.class);
        m.setAccessible(true);
        m.invoke(thread, false, 0L);
        // what ActivityThread.main would do now: others post to the main thread through this
        java.lang.reflect.Method g = ActivityThread.class.getDeclaredMethod("getHandler");
        g.setAccessible(true);
        java.lang.reflect.Field f = ActivityThread.class.getDeclaredField("sMainThreadHandler");
        f.setAccessible(true);
        f.set(null, g.invoke(thread));
        Sync.begin();
        // the main looper is the device's, shared by every app that runs
        // beside the one in front: a message that falls over (a service of
        // another process posting to it) must not take the device with it.
        // The message is dropped, the loop goes on.
        for (;;) {
            try { Looper.loop(); return; }
            catch (Throwable e) {
                android.util.Log.e("AndroidRuntime", "main looper message fell over (device stays)", e);
                try { Am.fell(e.getClass().getName()); } catch (Throwable x) { }
            }
        }
    }

    /** Pages and services of other packages (ours, "android") run in the process of the app. Their Application is made here, before LoadedApk.makeApplication would do it: that also takes
     * their rules for the network for those of the process. If the app has rules for some domains it ended there, and otherwise it was left without its own: which certificates it trusts, and its pins. */
    static void beside(android.content.pm.ApplicationInfo i) { application(i); }

    /** The Application of another package that runs in this process, made if it is not there yet.
     * Google services keep their state in their own Application class, so theirs is really made. */
    private static final java.util.concurrent.ConcurrentHashMap<String, Object> applicationLocks = new java.util.concurrent.ConcurrentHashMap<>();
    static android.app.Application application(android.content.pm.ApplicationInfo i) {
        if (i.packageName.equals(Pm.get().app.packageName)) return thread.getApplication();
        // An Application whose onCreate is still running on another thread is already the
        // Application of its package. Waiting for it deadlocks when that onCreate waits for
        // work (a broadcast, a future) that itself asks for the Application.
        android.app.Application a = processApplications.get(i.processName);
        if (a == null) a = peek(i);
        if (a != null) return a;
        // Another process of this package has its own Application and its own
        // loader: handing that one to the main process (or the other way round)
        // is the ClassCastException in Play's download/instant graph, where the
        // singleton of one loader is cast to the graph class of the other.
        synchronized (applicationLocks.computeIfAbsent(i.packageName, k -> new Object())) { a = peek(i); return a != null ? a : applicationBeside(i); }
    }
    private static android.app.Application peek(android.content.pm.ApplicationInfo i) {
        try {
            Object k = thread.getPackageInfoNoCheck(i, Am.compat());
            java.lang.reflect.Field f = k.getClass().getDeclaredField("mApplication");
            f.setAccessible(true);
            return (android.app.Application) f.get(k);
        } catch (Throwable e) { return null; }
    }
    /** The process name and initial Application are one pair of fields for the whole
     *  device, so only one thread may wear another process at a time. A thread that
     *  cannot have them within fifteen seconds runs with its uid alone rather than
     *  deadlocking against work the holder is waiting for: identity of the caller
     *  stays right, only the process name it would read is the foreground one. */
    private static final java.util.concurrent.locks.ReentrantLock processLock = new java.util.concurrent.locks.ReentrantLock();
    static void asProcess(String process, android.app.Application a, Runnable r) {
        if (process == null) { r.run(); return; }
        String pkg = process.split(":")[0];
        int wasUid = GApps.core(pkg) ? Sys.caller(GApps.uid(pkg)) : -1;
        boolean held = false;
        try { held = processLock.tryLock(60, java.util.concurrent.TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        if (!held) {
            android.util.Log.w("pocketdroid", "process identity of " + process + " not had in 60 s; running with the foreground one");
            try { r.run(); } finally { if (wasUid >= 0) Sys.caller(wasUid); }
            return;
        }
        try {
            java.lang.reflect.Field bf = ActivityThread.class.getDeclaredField("mBoundApplication");
            bf.setAccessible(true);
            Object bound = bf.get(thread);
            java.lang.reflect.Field pf = bound.getClass().getDeclaredField("processName");
            pf.setAccessible(true);
            java.lang.reflect.Field inf = ActivityThread.class.getDeclaredField("mInitialApplication");
            inf.setAccessible(true);
            String was = (String) pf.get(bound);
            Object wasApp = inf.get(thread);
            // the process name is read from both places, depending on who asks
            java.lang.reflect.Field af = bound.getClass().getDeclaredField("appInfo");
            af.setAccessible(true);
            android.content.pm.ApplicationInfo info = (android.content.pm.ApplicationInfo) af.get(bound);
            String wasInfo = info == null ? null : info.processName;
            pf.set(bound, process);
            if (info != null) info.processName = process;
            if (a != null) inf.set(thread, a);
            ClassLoader wasCl = Thread.currentThread().getContextClassLoader();
            // the class loader of its class, not a.getClassLoader(): before attach
            // the Application has no base context yet and that call falls over
            if (a != null) Thread.currentThread().setContextClassLoader(a.getClass().getClassLoader());
            // ActivityThread.currentProcessName() reads a static of its own, not
            // mBoundApplication: an app that chooses its graph by process (Play's
            // download and instant processes do) otherwise builds the main
            // process's graph here and casts it to its own, which fails
            java.lang.reflect.Field cpf = null, caf = null; Object wasCp = null, wasCa = null;
            try { cpf = ActivityThread.class.getDeclaredField("sCurrentProcessName"); cpf.setAccessible(true); wasCp = cpf.get(null); cpf.set(null, process); } catch (Throwable e) { cpf = null; }
            try { caf = ActivityThread.class.getDeclaredField("sCurrentApplicationPackageName"); caf.setAccessible(true); wasCa = caf.get(null); caf.set(null, pkg); } catch (Throwable e) { caf = null; }
            try { r.run(); } finally { if (cpf != null) try { cpf.set(null, wasCp); } catch (Throwable e) { } if (caf != null) try { caf.set(null, wasCa); } catch (Throwable e) { } Thread.currentThread().setContextClassLoader(wasCl); pf.set(bound, was); if (info != null) info.processName = wasInfo; inf.set(thread, wasApp); }
        } catch (Throwable e) {
            // reflection failed before r ran, or r itself threw: never run it twice
            if (e instanceof RuntimeException) throw (RuntimeException) e;
            if (e instanceof Error) throw (Error) e;
            r.run();
        } finally {
            processLock.unlock();
            if (wasUid >= 0) Sys.caller(wasUid);
        }
    }
    /** Waits for work that itself needs the process fields: whoever wears a
     *  process and waits for a service being made would otherwise hold the
     *  maker out for the whole timeout, and every thread behind it too, the
     *  main thread included. The fields are put back as they were. */
    static boolean awaitProcessFree(java.util.concurrent.CountDownLatch l, long seconds) throws InterruptedException {
        if (!processLock.isHeldByCurrentThread()) return l.await(seconds, java.util.concurrent.TimeUnit.SECONDS);
        int held = processLock.getHoldCount();
        Object[] was = identity();
        for (int i = 0; i < held; i++) processLock.unlock();
        try { return l.await(seconds, java.util.concurrent.TimeUnit.SECONDS); }
        finally {
            for (int i = 0; i < held; i++) processLock.lock();
            if (was != null) identity(was);
        }
    }
    private static Object[] identity() {
        try {
            java.lang.reflect.Field bf = ActivityThread.class.getDeclaredField("mBoundApplication");
            bf.setAccessible(true);
            Object bound = bf.get(thread);
            java.lang.reflect.Field pf = bound.getClass().getDeclaredField("processName");
            pf.setAccessible(true);
            java.lang.reflect.Field af = bound.getClass().getDeclaredField("appInfo");
            af.setAccessible(true);
            android.content.pm.ApplicationInfo info = (android.content.pm.ApplicationInfo) af.get(bound);
            java.lang.reflect.Field inf = ActivityThread.class.getDeclaredField("mInitialApplication");
            inf.setAccessible(true);
            Object cp = null, ca = null;
            try { java.lang.reflect.Field f = ActivityThread.class.getDeclaredField("sCurrentProcessName"); f.setAccessible(true); cp = f.get(null); } catch (Throwable e) { }
            try { java.lang.reflect.Field f = ActivityThread.class.getDeclaredField("sCurrentApplicationPackageName"); f.setAccessible(true); ca = f.get(null); } catch (Throwable e) { }
            return new Object[] { pf.get(bound), info == null ? null : info.processName, inf.get(thread), cp, ca };
        } catch (Throwable e) { return null; }
    }
    private static void identity(Object[] was) {
        try {
            java.lang.reflect.Field bf = ActivityThread.class.getDeclaredField("mBoundApplication");
            bf.setAccessible(true);
            Object bound = bf.get(thread);
            java.lang.reflect.Field pf = bound.getClass().getDeclaredField("processName");
            pf.setAccessible(true);
            java.lang.reflect.Field af = bound.getClass().getDeclaredField("appInfo");
            af.setAccessible(true);
            android.content.pm.ApplicationInfo info = (android.content.pm.ApplicationInfo) af.get(bound);
            java.lang.reflect.Field inf = ActivityThread.class.getDeclaredField("mInitialApplication");
            inf.setAccessible(true);
            pf.set(bound, was[0]);
            if (info != null) info.processName = (String) was[1];
            inf.set(thread, was[2]);
            // the statics too: whoever wore a process while this thread waited
            // changed them, and code that chooses its graph by process name
            // would otherwise build the other process's graph here
            if (was.length > 3) try { java.lang.reflect.Field f = ActivityThread.class.getDeclaredField("sCurrentProcessName"); f.setAccessible(true); f.set(null, was[3]); } catch (Throwable e) { }
            if (was.length > 4) try { java.lang.reflect.Field f = ActivityThread.class.getDeclaredField("sCurrentApplicationPackageName"); f.setAccessible(true); f.set(null, was[4]); } catch (Throwable e) { }
        } catch (Throwable e) { }
    }
    /** One class loader per other process of a package. Without it the download
     *  process of Play shares the main process's static graph and casts it to the
     *  Application class of its own process, which it is not. */
    private static final java.util.concurrent.ConcurrentHashMap<String, ClassLoader> processLoaders = new java.util.concurrent.ConcurrentHashMap<>();
    /** The process this thread is wearing, as ActivityThread.currentProcessName() says it. */
    static String currentProcess() {
        // this framework's currentProcessName() reads mBoundApplication.processName,
        // which asProcess wears; there is no sCurrentProcessName static in it
        try {
            java.lang.reflect.Field bf = ActivityThread.class.getDeclaredField("mBoundApplication"); bf.setAccessible(true);
            Object bound = bf.get(thread);
            java.lang.reflect.Field pf = bound.getClass().getDeclaredField("processName"); pf.setAccessible(true);
            Object v = pf.get(bound); return v instanceof String ? (String) v : null;
        } catch (Throwable e) { return null; }
    }
    /** Every other process that has been made here beside the app. */
    static java.util.Set<String> processes() { return new java.util.HashSet<>(processApplications.keySet()); }
    static ClassLoader loader(String process, ClassLoader fallback) {
        ClassLoader l = process == null ? null : processLoaders.get(process);
        return l != null ? l : fallback;
    }
    private static ClassLoader processLoader(android.content.pm.ApplicationInfo i, String process, ClassLoader parent) {
        return processLoaders.computeIfAbsent(process, p -> {
            StringBuilder path = new StringBuilder(i.sourceDir);
            if (i.splitSourceDirs != null) for (String s : i.splitSourceDirs) path.append(':').append(s);
            if (i.sharedLibraryFiles != null) for (String s : i.sharedLibraryFiles) path.append(':').append(s);
            ClassLoader boot = parent == null ? null : parent.getParent();
            return new dalvik.system.PathClassLoader(path.toString(), i.nativeLibraryDir, boot);
        });
    }
    /** A context that answers with the loader of its process. It stays the
     *  ContextImpl it was: code of Google services casts its context to that
     *  class and a wrapper around it is refused. */
    static android.content.Context withLoader(android.content.Context c, ClassLoader l) {
        if (l == null || c.getClassLoader() == l) return c;
        try {
            java.lang.reflect.Field f = c.getClass().getDeclaredField("mClassLoader");
            f.setAccessible(true);
            f.set(c, l);
        } catch (Throwable e) { android.util.Log.w("pocketdroid", "classloader of a context", e); }
        return c;
    }
    private static final java.util.concurrent.ConcurrentHashMap<String, android.app.Application> processApplications = new java.util.concurrent.ConcurrentHashMap<>();
    /** The Application of another process of a package: its app component factory may make a
     *  different Application class for that process (Play's download process does), and its
     *  services cast getApplication() to that class. */
    static android.app.Application processApplication(android.content.pm.ApplicationInfo i, String process) {
        if (process == null || process.equals(i.processName)) return application(i);
        // Google services' other processes share the main Application here: their
        // chimera modules are loaded by the main loader and cast what they load to
        // interfaces of that loader, so a second loader or a second Application
        // breaks every such cast, in whichever order the pieces happen to start.
        if (i.packageName.equals("com.google.android.gms") || i.packageName.equals("com.google.android.gsf")) return application(i);
        android.app.Application a = processApplications.get(process);
        if (a != null) return a;
        ensureData(i);
        creatingPackages.add(i.packageName);
        try { return processApplicationNow(i, process); } finally { creatingPackages.remove(i.packageName); }
    }
    private static android.app.Application processApplicationNow(android.content.pm.ApplicationInfo i, String process) {
        synchronized (applicationLocks.computeIfAbsent(process, k -> new Object())) {
            android.app.Application a = processApplications.get(process);
            if (a != null) return a;
            try {
                Object k = thread.getPackageInfoNoCheck(i, Am.compat());
                Class<?> x = Class.forName("android.app.ContextImpl");
                java.lang.reflect.Method m = x.getDeclaredMethod("createAppContext", ActivityThread.class, k.getClass()), o = x.getDeclaredMethod("setOuterContext", android.content.Context.class);
                m.setAccessible(true); o.setAccessible(true);
                android.content.Context c = (android.content.Context) m.invoke(null, thread, k);
                java.lang.reflect.Method factory = k.getClass().getDeclaredMethod("getAppFactory");
                factory.setAccessible(true);
                Object fac = factory.invoke(k);
                ClassLoader mainCl = (ClassLoader) k.getClass().getMethod("getClassLoader").invoke(k);
                android.app.Application made;
                // the factory chooses by the process it thinks it is in
                android.app.Application[] box = new android.app.Application[1];
                java.util.function.Function<ClassLoader, android.app.Application> make = cl -> {
                    android.app.Application[] one = new android.app.Application[1];
                    asProcess(process, null, () -> {
                        // A process with a loader of its own gets its own copy of the
                        // app component factory too: the factory chooses the
                        // Application class by process (Play's download process has
                        // another graph than its main process), and a copy of the
                        // factory makes that class in this loader, not the main one.
                        // Loading i.className directly here gave the main process's
                        // Application to every process, whose singleton then cast
                        // the download graph to the main graph and failed.
                        if (cl != mainCl) {
                            try {
                                String fn = i.appComponentFactory;
                                if (fn != null) {
                                    Object own = Class.forName(fn, true, cl).getDeclaredConstructor().newInstance();
                                    one[0] = (android.app.Application) own.getClass().getMethod("instantiateApplication", ClassLoader.class, String.class).invoke(own, cl, i.className);
                                    android.util.Log.i("pocketdroid", "application of " + process + ": " + one[0].getClass().getName());
                                    return;
                                }
                            } catch (Throwable e) { android.util.Log.w("pocketdroid", "factory of " + process, e); }
                            try { one[0] = i.className == null ? new android.app.Application() : (android.app.Application) Class.forName(i.className, true, cl).getDeclaredConstructor().newInstance(); return; }
                            catch (Throwable e) { one[0] = new android.app.Application(); return; }
                        }
                        try { one[0] = (android.app.Application) fac.getClass().getMethod("instantiateApplication", ClassLoader.class, String.class).invoke(fac, cl, i.className); }
                        catch (Throwable e) {
                            // a factory that only knows its main process: the class itself, or a plain Application
                            try { one[0] = i.className == null ? new android.app.Application() : (android.app.Application) Class.forName(i.className, true, cl).getDeclaredConstructor().newInstance(); }
                            catch (Throwable y) { one[0] = new android.app.Application(); }
                        }
                    });
                    return one[0];
                };
                // Another process of a core package gets a loader of its own, as on
                // a phone: Play's download process otherwise shares the main
                // process's static graph singleton and casts it to the graph class
                // of its own process. An ordinary app's other process shares the
                // loader, as it shares this one process: its statics are the app's.
                ClassLoader cl = GApps.core(i.packageName) ? processLoader(i, process, mainCl) : mainCl;
                c = withLoader(c, cl);
                made = make.apply(cl);
                final android.app.Application ready = made;
                java.lang.reflect.Method attach = android.app.Application.class.getDeclaredMethod("attach", android.content.Context.class);
                attach.setAccessible(true);
                // attachBaseContext runs inside attach, and an app that chooses
                // its graph by process (Play) reads and caches its process name
                // there: outside this process it caches the foreground name and
                // its download/instant services then cast the main graph
                android.content.Context cc = c;
                asProcess(process, ready, () -> { try { attach.invoke(ready, cc); o.invoke(cc, ready); } catch (Throwable e) { throw new RuntimeException(e); } });
                java.lang.reflect.Field l = ActivityThread.class.getDeclaredField("mAllApplications");
                l.setAccessible(true);
                ((java.util.ArrayList<android.app.Application>) l.get(thread)).add(made);
                processApplications.put(process, ready);
                asProcess(process, ready, () -> { try { ready.onCreate(); } catch (Throwable e) { android.util.Log.w("pocketdroid", "onCreate of " + process, e); } });
                return ready;
            } catch (Throwable e) { android.util.Log.w("pocketdroid", "application of " + process, e); return application(i); }
        }
    }
    private static final ThreadLocal<java.util.HashSet<String>> creating = ThreadLocal.withInitial(java.util.HashSet::new);
    private static final java.util.Set<String> creatingPackages = java.util.concurrent.ConcurrentHashMap.newKeySet();
    static boolean creating(String pkg) { return creatingPackages.contains(pkg); }
    private static android.app.Application applicationBeside(android.content.pm.ApplicationInfo i) {
        // Its Application may ask for its own service while it is being made; that service is queued and finds the
        // Application ready. Making a second one here would replace it with a plain Application.
        if (!creating.get().add(i.packageName)) return null;
        try { return applicationBesideNow(i); } finally { creating.get().remove(i.packageName); }
    }
    private static android.app.Application applicationBesideNow(android.content.pm.ApplicationInfo i) {
        creatingPackages.add(i.packageName);
        try { return applicationBesideReady(i); } finally { creatingPackages.remove(i.packageName); }
    }
    /** A package beside the app has its own data folders, as an installed system app does. */
    static void ensureData(android.content.pm.ApplicationInfo i) {
        for (String base : new String[] { "/data/user/0/", "/data/user_de/0/" })
            for (String d : new String[] { "", "/files", "/cache", "/code_cache", "/databases", "/shared_prefs" })
                new java.io.File(base + i.packageName + d).mkdirs();
    }
    private static android.app.Application applicationBesideReady(android.content.pm.ApplicationInfo i) {
        ensureData(i);
        try {
            Object k = thread.getPackageInfoNoCheck(i, Am.compat());
            java.lang.reflect.Field f = k.getClass().getDeclaredField("mApplication");
            f.setAccessible(true);
            if (f.get(k) != null) return (android.app.Application) f.get(k);
            Class<?> x = Class.forName("android.app.ContextImpl");
            java.lang.reflect.Method m = x.getDeclaredMethod("createAppContext", ActivityThread.class, k.getClass()), o = x.getDeclaredMethod("setOuterContext", android.content.Context.class);
            m.setAccessible(true); o.setAccessible(true);
            android.content.Context c = (android.content.Context) m.invoke(null, thread, k);
            Class<? extends android.app.Application> cls = android.app.Application.class;
            if (GApps.core(i.packageName) && i.className != null) try { cls = Class.forName(i.className, true, c.getClassLoader()).asSubclass(android.app.Application.class); } catch (Throwable e) { android.util.Log.w("pocketdroid", "application class of " + i.packageName, e); }
            android.app.Application a;
            // newApplication attaches, and attachBaseContext may read and cache
            // the process name: it must already be this package's process
            android.app.Application[] box = new android.app.Application[1];
            Class<? extends android.app.Application> want = cls;
            asProcess(i.processName, null, () -> {
                try { box[0] = android.app.Instrumentation.newApplication(want, c); }
                catch (Throwable e) { android.util.Log.w("pocketdroid", "application of " + i.packageName + " beside another app", e); try { box[0] = android.app.Instrumentation.newApplication(android.app.Application.class, c); } catch (Throwable y) { throw new RuntimeException(y); } }
            });
            a = box[0];
            o.invoke(c, a);
            // (this list also keeps `k`, which the thread itself holds only weakly)
            java.lang.reflect.Field l = ActivityThread.class.getDeclaredField("mAllApplications");
            l.setAccessible(true);
            ((java.util.ArrayList<android.app.Application>) l.get(thread)).add(a);
            f.set(k, a);
            android.app.Application made = a;
            if (GApps.core(i.packageName)) asProcess(i.processName, made, () -> { try { made.onCreate(); } catch (Throwable e) { android.util.Log.w("pocketdroid", "onCreate of " + i.packageName, e); } });
            creating.get().remove(i.packageName);
            try { Am.get().replay(i.packageName); } catch (Throwable e) { android.util.Log.w("pocketdroid", "replay of " + i.packageName, e); }
            return a;
        } catch (Exception e) { android.util.Log.w("pocketdroid", "a page of " + i.packageName, e); return null; }
    }

    /** Opens the app, or the home screen if that is not possible: then it says why. */
    private static String open() throws Exception {
        String name = file.substring(file.lastIndexOf('/') + 1), why;
        if (GApps.systemFile(file)) { Pm.get().install(file); return null; }
        if (!new java.io.File(Bundles.base(file)).exists()) { android.util.Log.e("pocketdroid", "is not there any more: " + file); why = tr("{0} is no longer in the storage folder. Install the app again.", name); }
        else try { Pm.get().install(file); return null; } catch (Exception e) { android.util.Log.e("pocketdroid", "cannot be opened: " + file, e); why = tr("{0} can't be opened because the file is damaged. Install the app again.", name); }
        android.util.Log.e("pocketdroid", "in /data/app: " + java.util.Arrays.toString(new java.io.File("/data/app").list()));
        Apps.lost(file);
        file = "/system/app/home.apk";
        Pm.get().install(file);
        return why;
    }

    private static Configuration cfg;
    private static int seq;
    /** The languages of the device. This is one process, so `Locale.getDefault` is what the app has chosen for itself from some moment on: taken from there, the device seemed to speak another
     *  language as soon as it was turned, and activities that do not deal with that were made anew, which ends a game. */
    private static android.os.LocaleList locales = android.os.LocaleList.forLanguageTags(android.os.SystemProperties.get("pocketdroid.locales"));
    static Locale locale() { return locales.get(0); }
    /** The device speaks another language from now on. `tags`: languages, the best one first, with commas between them */
    static void speaks(String tags) {
        android.os.LocaleList l = android.os.LocaleList.forLanguageTags(Sys.spoken(tags));
        if (l.equals(locales)) return;
        locales = l;
        android.os.SystemProperties.set("persist.sys.locale", l.get(0).toLanguageTag());
        android.os.SystemProperties.set("pocketdroid.locales", l.toLanguageTags());
        Settings.get().put("system", "system_locales", l.toLanguageTags());
        Sys.host("language " + l.toLanguageTags());
        Atm.get().follow(true);
        clock();
        Am.get().news(new android.content.Intent(android.content.Intent.ACTION_LOCALE_CHANGED));
    }
    /** And stands in another time zone. */
    static void stands(String zone) {
        if (zone.equals(android.os.SystemProperties.get("persist.sys.timezone"))) return;
        android.os.SystemProperties.set("persist.sys.timezone", zone);
        try { if (Am.get().app != null) Am.get().app.updateTimeZone(); } catch (android.os.RemoteException e) { }
        clock();
        Am.get().news(new android.content.Intent(android.content.Intent.ACTION_TIMEZONE_CHANGED).putExtra("time-zone", zone).putExtra("android.intent.extra.TIMEZONE", zone));
    }
    /** "12", "24" or null. As long as nobody has changed a setting the table of them can wait until the app asks for one. */
    static String hours() {
        if (new java.io.File("/data/system/settings").exists()) return Settings.get().get("system", "time_12_24");
        String h = android.os.SystemProperties.get("pocketdroid.hours");
        return h.isEmpty() ? null : h;
    }
    /** Hours up to 12 or up to 24: what was chosen, or else what the language has. Returns 0 and 1 for that and 2 for nothing chosen, as Android does. */
    static int clock() { String s = hours(); int n = "24".equals(s) ? 24 : "12".equals(s) ? 12 : 0; Sys.hours(n, config().getLayoutDirection() == android.view.View.LAYOUT_DIRECTION_RTL); return n == 24 ? 1 : n == 12 ? 0 : 2; }
    static void counts() {
        int n = clock();
        try { if (Am.get().app != null) Am.get().app.updateTimePrefs(n); } catch (android.os.RemoteException e) { }
        Am.get().news(new android.content.Intent(android.content.Intent.ACTION_TIME_CHANGED).putExtra("android.intent.extra.TIME_PREF_24_HOUR_FORMAT", n));
    }
    /** The device is held another way: the next one who asks gets a new one. */
    static void turned() { cfg = null; }
    static Configuration config() {
        if (cfg != null) return cfg;
        int[] d = Sys.display();
        Configuration c = new Configuration();
        c.setToDefaults();
        c.fontScale = 1f;
        c.densityDpi = d[2];
        c.screenWidthDp = c.compatScreenWidthDp = d[0] * 160 / d[2];
        c.screenHeightDp = c.compatScreenHeightDp = (d[1] - Wm.barHeight()) * 160 / d[2];
        c.smallestScreenWidthDp = c.compatSmallestScreenWidthDp = Math.min(d[0], d[1]) * 160 / d[2];
        c.orientation = d[0] <= d[1] ? Configuration.ORIENTATION_PORTRAIT : Configuration.ORIENTATION_LANDSCAPE;
        c.screenLayout = Configuration.reduceScreenLayout(Configuration.resetScreenLayout(0), Math.max(d[0], d[1]) * 160 / d[2], Math.min(d[0], d[1]) * 160 / d[2]);
        c.screenLayout = c.screenLayout & ~(Configuration.SCREENLAYOUT_LAYOUTDIR_MASK | Configuration.SCREENLAYOUT_ROUND_MASK) | Configuration.SCREENLAYOUT_LAYOUTDIR_LTR | Configuration.SCREENLAYOUT_ROUND_NO;
        c.colorMode = Configuration.COLOR_MODE_HDR_NO | Configuration.COLOR_MODE_WIDE_COLOR_GAMUT_NO;
        c.touchscreen = Configuration.TOUCHSCREEN_FINGER;
        c.keyboard = Configuration.KEYBOARD_NOKEYS;
        c.keyboardHidden = Configuration.KEYBOARDHIDDEN_NO;
        c.hardKeyboardHidden = Configuration.HARDKEYBOARDHIDDEN_YES;
        c.navigation = Configuration.NAVIGATION_NONAV;
        c.uiMode = Configuration.UI_MODE_TYPE_NORMAL | Configuration.UI_MODE_NIGHT_NO;
        c.setLocales(locales);
        c.windowConfiguration.setBounds(new Rect(0, 0, d[0], d[1]));
        c.windowConfiguration.setAppBounds(new Rect(0, 0, d[0], d[1]));
        c.windowConfiguration.setWindowingMode(1);
        c.windowConfiguration.setActivityType(1);
        c.windowConfiguration.setRotation(d[4]);
        c.seq = ++seq;
        return cfg = c;
    }
}
