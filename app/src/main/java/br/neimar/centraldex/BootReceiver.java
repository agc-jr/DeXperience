package br.neimar.centraldex;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Starts watching for displays when the phone turns on (and after an app update). */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        WatchService.startIfEnabled(c);
    }
}
