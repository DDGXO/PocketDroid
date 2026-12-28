package id.pocketdroid.tambal;
import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;
import java.io.*;
import java.lang.reflect.*;
/** An app that loads a part of itself later, as those with modules and with patches do: tests/tambal.sh. The property debug.bagian says which one: the module luar1 or luar2, which has
 *  classes that this one goes on from, tambalan, whose class takes the place of the one in here, or induk and kakek, a loader above the one of the app
 *  with a class of the same name as one in here, from which another one goes on or not. */
public class Tambal extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        String part = "", said;
        try {
            part = (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, "debug.bagian");
            if (!part.isEmpty()) load(part, part.equals("tambalan"));
            said = part.startsWith("luar") ? Bagian.all() : twin();
        } catch (Throwable e) { said = "WRONG: " + e; Log.w("Tambal", e); }
        Log.i("Tambal", part + ": " + said);
        TextView t = new TextView(this); t.setText(said); setContentView(t);
    }
    void load(String part, boolean first) throws Exception {
        boolean way = part.equals("belok"); if (way) part = "kakek";
        File f = new File(getCodeCacheDir(), part + ".dex");
        try (InputStream i = getAssets().open(part + ".dex"); OutputStream o = new FileOutputStream(f)) { byte[] b = new byte[8192]; for (int n; (n = i.read(b)) > 0; ) o.write(b, 0, n); }
        ClassLoader l = getClassLoader();
        // a loader above that has no classes, but knows somebody who has
        if (way) { ClassLoader q = new dalvik.system.PathClassLoader(f.getPath(), l.getParent()); Field p = ClassLoader.class.getDeclaredField("parent"); p.setAccessible(true); p.set(l, new ClassLoader(l.getParent()) { @Override protected Class<?> loadClass(String n, boolean r) throws ClassNotFoundException { return n.equals("id.pocketdroid.tambal.Sendiri") ? q.loadClass(n) : super.loadClass(n, r); } }); return; }
        if (part.equals("induk") || part.equals("kakek")) { Field p = ClassLoader.class.getDeclaredField("parent"); p.setAccessible(true); p.set(l, new dalvik.system.PathClassLoader(f.getPath(), l.getParent())); return; }
        l.getClass().getMethod("addDexPath", String.class).invoke(l, f.getPath());
        if (!first) return;
        Field p = Class.forName("dalvik.system.BaseDexClassLoader").getDeclaredField("pathList"); p.setAccessible(true);
        Field e = p.get(l).getClass().getDeclaredField("dexElements"); e.setAccessible(true);
        Object[] a = (Object[]) e.get(p.get(l)); int n = a.length; Object x = a[n - 1];
        System.arraycopy(a, 0, a, 1, n - 1); a[0] = x;
    }
    static String twin() { Kembar k = new Kembar(); int n = 0; for (int i = 0; i < 20000; i++) n += Isi.twin(k);
        Bawah b = new Bawah(); int m = 0; for (int i = 0; i < 20000; i++) m += Isi.down(b) * 10 + b.top;
        Sendiri c = new Sendiri(); int o = 0; for (int i = 0; i < 20000; i++) o += Isi.only(c);
        return n == 20000 * 7 && m == 20000 * 43 && o == 20000 * 6 ? "ok" : "WRONG: " + n / 20000. + " " + m / 20000. + " " + o / 20000. + ", not 7 43 6"; }
}
/** What goes on from a class of another file */
class Anak extends Induk { int mine = 42; int mine() { return mine; } }
/** Between it and the class of the platform, whose static methods and fields it has, is one of another file. */
class Cicit extends Ukur { }
class Bagian {
    static String all() {
        Anak a = new Anak(); Luar l = new Luar(); long own = 0, up = 0, other = 0, made = 0; int still = 0, want = Ukur.want();
        for (int i = 0; i < 20000; i++) if (Isi.size() == want / 10 && Isi.field() == want % 10) still++;
        for (int i = 0; i < 20000; i++) { own += Isi.own(a); up += Isi.up(a); other += Isi.other(l); made += Isi.made(); }
        String s = own / 20000. + " " + up / 20000. + " " + other / 20000. + " " + made / 20000. + " " + still;
        return s.equals("42.0 11.0 5.0 53.0 20000") ? "ok" : "WRONG: " + s + ", not 42.0 11.0 5.0 53.0 20000";
    }
}
class Isi {
    static int size() { return Cicit.getDefaultSize(7, 0); }
    static int field() { return Cicit.X == null ? 1 : 0; }
    static int own(Anak a) { return a.mine; }
    static int up(Anak a) { return a.up; }
    static int other(Luar l) { return l.value; }
    static int made() { Anak a = new Anak(); return a.mine() + a.up; }
    static int only(Sendiri c) { return c.only; }
    static int down(Bawah b) { return b.down; }
    static int twin(Kembar k) { return k.seven; }
}
class Kembar { int seven = 7; }
/** In the same file, unless a loader above has another one */
class Atas { int top = 3; }
class Sendiri { int only = 6; }
class Bawah extends Atas { int down = 4; }
