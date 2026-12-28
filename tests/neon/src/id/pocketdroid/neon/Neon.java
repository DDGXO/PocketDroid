package id.pocketdroid.neon;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/** Decoders of apps (dav1d, openh264, libwebp) at work: how long they take for a picture, and what they make. The extra "uji": file,threads,passes;... */
public class Neon extends Activity {
    static native String uji(String path, int threads, int times);
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        TextView v = new TextView(this);
        v.setText("Neon");
        setContentView(v);
        String what = getIntent().getStringExtra("uji");
        new Thread(() -> {
            try {
                System.loadLibrary("neon");
                for (String one : what.split(";")) {
                    String[] w = one.split(",");
                    File f = new File(getFilesDir(), w[0]);
                    try (InputStream i = getAssets().open(w[0]); FileOutputStream o = new FileOutputStream(f)) { byte[] c = new byte[65536]; for (int n; (n = i.read(c)) > 0; ) o.write(c, 0, n); }
                    Log.i("Neon", uji(f.getPath(), Integer.parseInt(w[1]), Integer.parseInt(w[2])));
                }
            } catch (Throwable e) { Log.e("Neon", "WRONG", e); }
            Log.i("Uji", "done, all of them");
        }).start();
    }
}
