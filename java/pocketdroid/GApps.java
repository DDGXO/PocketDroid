package pocketdroid;

import android.content.pm.ApplicationInfo;
import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.xmlpull.v1.XmlPullParser;

/**
 * Google Play and Google services, when a GApps package has been put into the system image
 * (tools/dev/gapps.py). They are system apps like on a phone: every app may see and talk to the
 * core packages, their services and providers run here, and Play may install and update apps.
 * Nothing here pretends they exist when they were not installed.
 */
final class GApps {
    private GApps() { }

    static final String GMS = "com.google.android.gms";
    static final String GSF = "com.google.android.gsf";
    static final String PLAY = "com.android.vending";

    /** Packages every app may see and bind to, as on a phone with Google services. */
    private static final String[] CORE = {
        GMS, GSF, PLAY,
        "com.google.android.gsf.login",
        "com.google.android.configupdater",
        "com.google.android.packageinstaller",
        "com.google.android.gms.policy_sidecar_aps",
        "com.google.android.gms.policy_sidecar_o",
        "com.google.android.onetimeinitializer",
        "com.google.android.partnersetup",
        "com.google.android.syncadapters.contacts",
        "com.google.android.syncadapters.calendar",
        "com.google.android.backuptransport",
        "com.google.android.feedback",
        "com.google.android.printservice.recommendation",
        "com.google.android.webview",
        "com.google.android.marvin.talkback",
    };

    static boolean core(String pkg) { return pkg != null && Arrays.asList(CORE).contains(pkg); }

    /** Is this file in a read-only system partition? */
    static boolean systemFile(String file) {
        return file != null && (file.startsWith("/system/") || file.startsWith("/product/") || file.startsWith("/system_ext/") || file.startsWith("/vendor/"));
    }

    static boolean privilegedFile(String file) { return file != null && file.contains("/priv-app/"); }

    /** The core packages that are really in the image (or updated in /data/app), known or not yet looked into. */
    static List<Apps.App> installed() {
        Apps.indexSystem();
        ArrayList<Apps.App> l = new ArrayList<>();
        for (Apps.App a : Apps.list()) if (core(a.pkg)) l.add(a);
        return l;
    }

    static boolean present(String pkg) { if (!core(pkg)) return false; if (Apps.find(pkg) == null) Apps.reindex(); return Apps.find(pkg) != null; }

    /** Stable uids for the core packages, apart from the app that runs and from each other. */
    static int uid(String pkg) {
        if (GMS.equals(pkg)) return 10086;
        if (GSF.equals(pkg)) return 10086; // sharedUserId com.google.uid.shared, same uid as GMS
        if (PLAY.equals(pkg)) return 10088;
        return core(pkg) ? 10100 + Math.abs(pkg.hashCode() % 400) : Pm.UID + 1;
    }

    static String pkgForUid(int uid) {
        for (String pkg : CORE) if (uid(pkg) == uid && present(pkg)) return pkg;
        return null;
    }

    /** Mark an ApplicationInfo as the system/privileged app its file says it is. */
    static void mark(ApplicationInfo a, String file) {
        if (systemFile(file)) a.flags |= ApplicationInfo.FLAG_SYSTEM;
        if (privilegedFile(file)) a.privateFlags |= ApplicationInfo.PRIVATE_FLAG_PRIVILEGED;
    }

    static boolean action(String a) {
        return a != null && (a.startsWith("com.google.") || a.startsWith("com.android.vending") || a.startsWith("com.android.billingclient")
            || a.startsWith("android.accounts.") || a.startsWith("com.google.android.finsky")
            || a.equals("android.intent.action.BOOT_COMPLETED") || a.equals("android.intent.action.LOCKED_BOOT_COMPLETED") || a.equals("android.intent.action.PRE_BOOT_COMPLETED")
           );
    }

    private static Map<String, String> libraries;

    /** Shared libraries declared in etc/permissions of the system partitions: name -> jar. */
    static synchronized Map<String, String> libraries() {
        if (libraries != null) return libraries;
        LinkedHashMap<String, String> m = new LinkedHashMap<>();
        for (String part : new String[] { "/system", "/product", "/system_ext", "/vendor" }) {
            File[] fs = new File(part + "/etc/permissions").listFiles();
            if (fs == null) continue;
            Arrays.sort(fs);
            for (File f : fs) if (f.getName().endsWith(".xml")) readLibraries(f, part, m);
        }
        return libraries = m;
    }

    private static void readLibraries(File f, String part, Map<String, String> m) {
        try (FileInputStream in = new FileInputStream(f)) {
            XmlPullParser x = android.util.Xml.newPullParser();
            x.setInput(in, "UTF-8");
            for (int e = x.getEventType(); e != XmlPullParser.END_DOCUMENT; e = x.next()) {
                if (e != XmlPullParser.START_TAG || !"library".equals(x.getName())) continue;
                String name = x.getAttributeValue(null, "name"), file = x.getAttributeValue(null, "file");
                if (name == null || file == null) continue;
                if (!file.startsWith("/")) file = part + "/framework/" + file;
                if (new File(file).exists()) m.put(name, file);
            }
        } catch (Exception e) { android.util.Log.w("pocketdroid", "permissions " + f + ": " + e); }
    }
}
