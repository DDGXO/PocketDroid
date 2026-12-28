package id.pocketdroid.luar;

import android.app.*;
import android.content.Intent;
import android.os.Bundle;

/** Tests that are an app of their own, as Gradle makes them: they run in the process of the other app and have its classes, and their own. */
public class Luar extends Instrumentation {
    @Override public void onCreate(Bundle a) { super.onCreate(a); start(); }
    @Override public void onStart() {
        super.onStart();
        String r;
        try {
            Activity l = startActivitySync(new Intent().setClassName(getTargetContext(), "id.pocketdroid.suite.Uji$Layar").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            r = getContext().getPackageName() + " looks at " + l.getClass().getName() + " of " + getTargetContext().getPackageName() + ", own class " + (getClass().getClassLoader().loadClass("id.pocketdroid.luar.Luar") == Luar.class) + ", own archive " + getContext().getPackageCodePath().endsWith("/id.pocketdroid.luar-1/base.apk") + ", archives apart " + !getContext().getPackageCodePath().equals(getTargetContext().getPackageCodePath());
        } catch (Throwable e) { r = "" + e; }
        Bundle b = new Bundle(); b.putString("hasil", r); finish(7, b);
    }
}
