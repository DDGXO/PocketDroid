package id.pocketdroid.ramai;
import android.app.Activity;
import android.os.*;
import android.util.Log;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.nio.*;
import java.util.*;
/**
 * A feed that scrolls while the network works, as on a slow laptop: the main thread moves a list and has more to do for each picture (12 ms together),
 * a native thread waits in epoll and deciphers packets (0.3 to 1 ms each, 450 a second), two others get half a ms of work for each packet and sleep on a futex
 * until then, and two threads of Java have 0.6 ms of work every 6 ms. Nobody computes for long, all of them together need what one processor has. Extras: "kerja"
 * ms of the main thread besides the list, "paket" how many a second, "detik" how long, "pintu": the port of a server outside the app,
 * "tunggu" 1: each picture needs something that the two native threads make, behind all that they have to do already. tests/ramai.sh prints what is said here.
 */
public class Lonjak extends Activity implements Choreographer.FrameCallback {
    static native int ukur(); static native void mulai(int port); static native void selesai(); static native void tunggu(); static native void hasil(long[] to);
    static final int PACKET = 4096, BURST = 5;
    static volatile int sink; static volatile boolean over; static int heard; static final StringBuilder text = new StringBuilder();
    /** From the thread of the network, every few packets */
    static void dengar(int n) { heard++; text.setLength(0); for (int i = 0; i < 20; i++) text.append(n * i).append(','); sink += text.toString().hashCode(); }
    int extra(String k, int d) { String s = getIntent().getStringExtra(k); return s == null ? d : Integer.parseInt(s); }
    ListView list; boolean wait; long unit, every, last, work; int ms, secs, rate, n; boolean on; final long[] gap = new long[1 << 14]; final long[] java = new long[2];
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b); System.loadLibrary("lonjak"); ms = extra("kerja", 11); secs = extra("detik", 12); rate = extra("paket", 450); wait = extra("tunggu", 0) != 0;
        list = new ListView(this); setContentView(list);
        list.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return 1000000; }
            @Override public Object getItem(int i) { return i; }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View v, ViewGroup p) { TextView t = v != null ? (TextView) v : new TextView(Lonjak.this); t.setPadding(16, 12, 16, 12); t.setText("Kiriman " + i + ", ditulis " + i % 60 + " menit yang lalu\ndengan baris kedua " + i * 7919); return t; }
        });
        every = (long) (1e9 / getWindowManager().getDefaultDisplay().getRefreshRate());
        new Thread(this::direct, "sutradara").start();
    }
    static void nap(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { } }
    void direct() {
        try {
            nap(500); long best = Long.MAX_VALUE; for (int i = 0; i < 60; i++) { long t = System.nanoTime(); sink += Ramai.spin(200000); best = Math.min(best, System.nanoTime() - t); } unit = 200000L * 1000000 / best;
            ukur(); int k = ukur(), port = extra("pintu", 0); Log.i("ramai", "satu ms: Java " + unit + " putaran, AES " + k * PACKET / 1024 + " KiB");
            if (port == 0) { ServerSocket s = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")); port = s.getLocalPort(); new Thread(() -> serve(s), "server").start(); }
            mulai(port); for (int i = 0; i < 2; i++) { final int j = i; new Thread(() -> toil(j), "java" + i).start(); }
            runOnUiThread(() -> Choreographer.getInstance().postFrameCallback(this)); nap(3000);
            long[] a = new long[5], z = new long[5]; hasil(a); long ja = java[0] + java[1], began = System.nanoTime(); Log.i("ramai", "mulai"); on = true;
            nap(secs * 1000L); on = false; hasil(z); double s = (System.nanoTime() - began) / 1e9; long jz = java[0] + java[1]; int g = n; Log.i("ramai", "cukup");
            over = true; selesai(); nap(100);
            // the beat waits for a picture that is late, so it comes just as much later: 2 ms are more than any clock is wrong
            int late = 0; for (int i = 0; i < g; i++) if (gap[i] > every + 2000000) late++;
            Log.i("ramai", Ramai.row("jarak antar gambar", gap, g));
            Log.i("ramai", String.format(Locale.ROOT, "terlambat %d dari %d gambar (%.1f%%), %.1f per detik, terlama %.1f ms, thread utama %.1f ms; paket %.0f per detik, paling lama menunggu %.1f ms; kolam %.0f per detik, rata-rata %.2f ms, terlama %.1f; Java %.0f per detik",
                late, g, late * 100. / Math.max(1, g), g / s, Arrays.stream(gap, 0, g).max().orElse(0) / 1e6, work / 1e6 / Math.max(1, g), (z[0] - a[0]) / s, z[2] / 1e6, (z[1] - a[1]) / s, z[3] / 1e6, z[4] / 1e6, (jz - ja) / s));
        } catch (Exception e) { Log.e("ramai", "gagal", e); }
        Log.i("ramai", "selesai"); Log.i("Uji", "done, ramai");
    }
    @Override public void doFrame(long at) {
        long t = System.nanoTime(); if (over) return;
        if (on && last != 0 && n < gap.length) gap[n++] = t - last; last = t;
        Choreographer.getInstance().postFrameCallback(this);
        if (wait) tunggu(); list.scrollListBy(24); sink += Ramai.spin((int) (unit * ms)); if (on) work += System.nanoTime() - t;
    }
    void toil(int k) { while (!over) { sink += Ramai.spin((int) (unit * 6 / 10)); java[k]++; nap(5); } }
    /** Bursts of a few packets, each with the time when it left. What is late is sent all the same. */
    void serve(ServerSocket l) {
        try (Socket s = l.accept(); OutputStream o = s.getOutputStream()) {
            ByteBuffer b = ByteBuffer.allocate(PACKET * BURST).order(ByteOrder.LITTLE_ENDIAN); long next = System.nanoTime(), step = 1000000000L * BURST / rate;
            while (!over) { long now = System.nanoTime(); if (now < next) { nap(Math.max(1, (next - now) / 1000000)); continue; } next += step; for (int i = 0; i < BURST; i++) b.putLong(i * PACKET, now); o.write(b.array()); }
        } catch (IOException e) { }
    }
}
