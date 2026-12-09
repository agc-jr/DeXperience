package br.neimar.centraldex;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Bundle;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.ref.WeakReference;

/**
 * The first screen: what to do with the TV/monitor.
 *   Jogar      -> game launcher
 *   Assistir   -> streaming launcher
 *   Trabalhar  -> Samsung DeX desktop
 *   Espelhar   -> the phone's own screen on the TV
 * Opens by itself when a display connects (WatchService), from the app icon,
 * or from the quick settings tile.
 */
public class ChooserActivity extends BaseActivity implements DisplayManager.DisplayListener {
    /** The chooser open now, if any, so the vigia can move it to the DeX screen. */
    static WeakReference<ChooserActivity> sShown = new WeakReference<>(null);

    private TextView mStatus;
    private View mFirst;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        sShown = new WeakReference<>(this);
        int pad = Ui.dp(this, 28);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, Ui.dp(this, 20), pad, Ui.dp(this, 16));

        // Title and clock
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.text(this, "O que vamos fazer?", 30, Color.WHITE, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextClock clock = new TextClock(this);
        clock.setFormat24Hour("HH:mm");
        clock.setFormat12Hour("HH:mm");
        clock.setTextSize(28);
        clock.setTextColor(Ui.TEXT_DIM);
        head.addView(clock);
        root.addView(head);

        mStatus = Ui.text(this, "", 15, Ui.ACCENT, false);
        mStatus.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 18));
        root.addView(mStatus);

        // The four choices
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        mFirst = addCard(row, "🎮", "Jogar", "Seus jogos, prontos\npara o controle",
                v -> openGrid(Apps.GAMES));
        addCard(row, "📺", "Assistir", "Netflix, YouTube\ne outros", v -> openGrid(Apps.TV));
        addCard(row, "💻", "Trabalhar", "Área de trabalho\ndo Samsung DeX", v -> chooseDesktop());
        addCard(row, "📱", "Espelhar", "A tela do celular\nna TV", v -> chooseMirror());
        root.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // Footer
        LinearLayout foot = new LinearLayout(this);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        foot.setPadding(0, Ui.dp(this, 18), 0, 0);
        foot.addView(Ui.text(this, "Controle: A escolhe • B volta    Teclado: setas e Enter    Mouse: clique",
                14, Ui.TEXT_DIM, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        foot.addView(Ui.pill(this, "⚙  Configurações",
                v -> startActivity(new Intent(this, SettingsActivity.class))));
        root.addView(foot);

        setContentView(root);
        mFirst.requestFocus();

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                && !Prefs.get(this).getBoolean("asked_notif", false)) {
            Prefs.get(this).edit().putBoolean("asked_notif", true).apply();
            requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS }, 1);
        }
        WatchService.startIfEnabled(this);
        Apps.preload(this);   // the Jogar / Assistir lists open at once
    }

    private View addCard(LinearLayout row, String emoji, String title, String sub, View.OnClickListener l) {
        View c = Ui.card(this, emoji, title, sub, l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
        int m = Ui.dp(this, 10);
        lp.setMargins(m, m, m, m);
        row.addView(c, lp);
        return c;
    }

    @Override
    protected View defaultTarget() { return mFirst; }

    @Override
    protected void onResume() {
        super.onResume();
        ((DisplayManager) getSystemService(DISPLAY_SERVICE)).registerDisplayListener(this, null);
        refreshStatus();
    }

    @Override
    protected void onPause() {
        ((DisplayManager) getSystemService(DISPLAY_SERVICE)).unregisterDisplayListener(this);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (sShown.get() == this) sShown.clear();
        super.onDestroy();
    }

    /** The screen this chooser is on. */
    int displayId() {
        Display d = getWindowManager().getDefaultDisplay();
        return d != null ? d.getDisplayId() : Display.DEFAULT_DISPLAY;
    }

    private void refreshStatus() {
        Display ext = Dex.externalDisplay(this);
        String s;
        if (Dex.isDexMode(this))
            s = "Samsung DeX ligado" + (ext != null ? " • " + ext.getMode().getPhysicalWidth() + "x" + ext.getMode().getPhysicalHeight() : "");
        else if (ext != null)
            s = "Tela conectada (" + ext.getMode().getPhysicalWidth() + "x" + ext.getMode().getPhysicalHeight() + ") • espelhando o celular";
        else
            s = "Nenhuma TV ou monitor conectado";
        mStatus.setText(s);
    }

    @Override public void onDisplayAdded(int id) { refreshStatus(); }
    @Override public void onDisplayRemoved(int id) { refreshStatus(); }
    @Override public void onDisplayChanged(int id) { refreshStatus(); }

    private void openGrid(String list) {
        startActivity(new Intent(this, AppGridActivity.class).putExtra(AppGridActivity.EXTRA_LIST, list));
    }

    /** Trabalhar: the DeX desktop. */
    private void chooseDesktop() {
        if (Dex.isDexMode(this)) {
            moveTaskToBack(true);   // DeX is already on: just get out of the way
            return;
        }
        // Only the system can turn DeX on: open the panel with its tile. When DeX then
        // starts, the vigia knows the desktop was asked for and doesn't cover it.
        Prefs.get(this).edit().putLong("desktop_chosen_at", System.currentTimeMillis()).apply();
        if (Dex.openQuickSettings(this))
            Toast.makeText(this, "Toque em \"DeX\" no painel para ligar a área de trabalho", Toast.LENGTH_LONG).show();
        else if (!Dex.openDexSettings(this))
            Toast.makeText(this, "Ligue o DeX pelo painel rápido (deslize de cima para baixo)", Toast.LENGTH_LONG).show();
    }

    /** Espelhar: the phone's screen on the TV, i.e. DeX off. */
    private void chooseMirror() {
        if (!Dex.isDexMode(this)) {
            Toast.makeText(this, Dex.externalDisplay(this) != null
                    ? "O celular já está sendo espelhado na TV" : "Conecte a TV para espelhar o celular",
                    Toast.LENGTH_SHORT).show();
            moveTaskToBack(true);
            return;
        }
        // Apps can't turn DeX off, and on the S20 FE the quick panel doesn't either: the
        // way out is "Sair do DeX" in the DeX apps menu. Get out of the way and say where.
        Toast.makeText(this, "Para espelhar: abra o menu de apps do DeX (canto inferior esquerdo) e toque em \"Sair do DeX\"",
                Toast.LENGTH_LONG).show();
        moveTaskToBack(true);
    }
}
