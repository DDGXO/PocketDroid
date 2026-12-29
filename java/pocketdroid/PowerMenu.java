package pocketdroid;

import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;

import static pocketdroid.Sys.tr;

/** The menu a long press of the power key opens. A window, like the shade: what lies below goes on. */
final class PowerMenu {
    private static PowerMenu now;
    private final Context c = new ContextThemeWrapper(Boot.thread.getApplication(), android.R.style.Theme_DeviceDefault_Light);
    private final WindowManager w = c.getSystemService(WindowManager.class);
    private final FrameLayout all = new FrameLayout(c) {
        @Override public boolean dispatchKeyEvent(KeyEvent e) { if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) { if (e.getAction() == KeyEvent.ACTION_UP) shut(); return true; } return super.dispatchKeyEvent(e); }
    };
    private int dp(float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static void open() { if (now != null) { shut(); return; } now = new PowerMenu(); }
    static void shut() { PowerMenu m = now; now = null; if (m != null) m.w.removeView(m.all); }

    private PowerMenu() {
        all.setBackgroundColor(0x99000000);
        all.setOnClickListener(v -> shut());
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL); l.setPadding(dp(8), dp(8), dp(8), dp(8));
        GradientDrawable g = new GradientDrawable(); g.setColor(Color.WHITE); g.setCornerRadius(dp(20));
        l.setBackground(g); l.setClipToOutline(true);
        l.addView(row(tr("Power off"), () -> { shut(); Wm.power(false); }));
        l.addView(row(tr("Screenshot"), () -> { shut(); shot(0); }));
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(dp(260), -2, Gravity.CENTER);
        all.addView(l, p);
        WindowManager.LayoutParams q = new WindowManager.LayoutParams(-1, -1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT);
        q.setTitle("PowerMenu");
        w.addView(all, q);
    }
    private TextView row(String text, Runnable act) {
        TextView t = new TextView(c);
        t.setText(text); t.setTextSize(17); t.setTextColor(0xff1a1a1a);
        t.setPadding(dp(20), dp(16), dp(20), dp(16));
        t.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x22000000), null, new ColorDrawable(-1)));
        t.setOnClickListener(v -> act.run());
        return t;
    }
    /** The menu is gone first; the picture comes a frame or two later. */
    private void shot(int tries) {
        new Handler(Sys.mainLooper()).postDelayed(() -> {
            int[] px = Sys.screen(), d = Sys.display();
            if (px == null || px.length < d[0] * d[1]) { if (tries < 20) shot(tries + 1); return; }
            try {
                File dir = new File(Store.ROOT, "Pictures/Screenshots"); dir.mkdirs();
                File f = new File(dir, "Screenshot_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".png");
                try (FileOutputStream o = new FileOutputStream(f)) { Bitmap.createBitmap(px, d[0], d[1], Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, o); }
                Store.toast(tr("Screenshot saved"));
            } catch (IOException e) { Store.toast(tr("The screenshot could not be saved")); }
        }, tries == 0 ? 350 : 100);
    }
}
