// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
package app.fling.padtest;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.view.View;

/** A frame-rate test for LIVE: a bar crosses the screen and a counter changes on every frame,
 *  so screen capture always has something new (am start -n app.fling.padtest/.Anim). */
public class Anim extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(new Moving(this));
    }

    static final class Moving extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private long frame, t0;
        private int fps, n;

        Moving(Context c) { super(c); }

        @Override protected void onDraw(Canvas c) {
            long now = System.nanoTime();
            if (t0 == 0) t0 = now;
            n++;
            if (now - t0 >= 1_000_000_000L) { fps = n; n = 0; t0 = now; }
            frame++;
            c.drawColor(0xFF101216);
            float w = getWidth(), h = getHeight();
            float x = (frame * 12) % (w + 200) - 200;
            p.setColor(0xFF3E8BFF);
            c.drawRect(x, h * 0.4f, x + 200, h * 0.6f, p);
            p.setColor(0xFFFFFFFF);
            p.setTextSize(h * 0.08f);
            c.drawText("TV draws " + fps + " fps · frame " + frame, w * 0.05f, h * 0.2f, p);
            invalidate();                                   // next frame at once
        }
    }
}
