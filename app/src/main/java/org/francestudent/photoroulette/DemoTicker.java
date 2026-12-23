package org.francestudent.photoroulette;

import android.os.Handler;

final class DemoTicker implements Runnable {
    private final MainActivity activity;
    private final Handler handler;

    DemoTicker(MainActivity mainActivity, Handler handler) {
        this.activity = mainActivity;
        this.handler = handler;
    }

    @Override // java.lang.Runnable
    public void run() {
        if (this.activity.onDemoTick()) {
            this.handler.postDelayed(this, 250L);
        }
    }
}
