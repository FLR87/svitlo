package ua.flr.svitlo;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;

/** Будильник: прокинувся, показав що треба, поставив наступний. */
public class Tick extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        Context c = context.getApplicationContext();
        if (Engine.TEST.equals(intent.getAction())) {
            Engine.show(c, 4, "off", "Тест пройшов", "Будильник спрацював. Так само приходитимуть сповіщення про світло.", null, false);
            return;
        }
        PendingResult r = goAsync();
        PowerManager.WakeLock w = c.getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "svitlo:tick");
        w.setReferenceCounted(false);
        w.acquire(50_000);
        new Thread(() -> {
            try { Engine.run(c, true); } finally { w.release(); r.finish(); }
        }).start();
    }
}
