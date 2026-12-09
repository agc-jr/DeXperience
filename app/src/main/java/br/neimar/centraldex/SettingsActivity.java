package br.neimar.centraldex;

import android.app.StatusBarManager;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Turning the automatic opening on/off, and the permissions it needs. */
public class SettingsActivity extends BaseActivity {
    private TextView mAuto, mOverlay, mBattery, mNotif, mLog, mKey, mFit, mFitPerm;

    @Override
    protected void onKeySeen() {
        if (mKey != null) mKey.setText("Recebido: " + sLastKey);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        int pad = Ui.dp(this, 24);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, Ui.dp(this, 16), pad, Ui.dp(this, 16));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = Ui.pill(this, "←  Voltar", v -> finish());
        head.addView(back);
        TextView title = Ui.text(this, "Configurações", 26, Color.WHITE, true);
        title.setPadding(Ui.dp(this, 18), 0, 0, 0);
        head.addView(title);
        root.addView(head);

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, Ui.dp(this, 10), 0, 0);

        mAuto = row(list, "Abrir sozinho quando conectar uma TV ou monitor",
                "Fica esperando em segundo plano, com uma notificação discreta.", "", v -> {
                    boolean on = !Prefs.autoOpen(this);
                    Prefs.setAutoOpen(this, on);
                    if (on) WatchService.startIfEnabled(this); else WatchService.stop(this);
                    refresh();
                });
        mOverlay = row(list, "Permissão para abrir por cima dos outros apps",
                "Necessária para a tela de escolha abrir sozinha. Sem ela, aparece uma notificação para tocar.",
                "Permitir", v -> startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()))));
        mBattery = row(list, "Bateria sem restrições",
                "Para o Android não fechar a espera em segundo plano.", "Permitir", v -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:" + getPackageName())));
                    } catch (RuntimeException e) {
                        startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                    }
                });
        mNotif = row(list, "Notificações", "Usadas quando a permissão de cima não foi dada.", "Abrir",
                v -> startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())));
        row(list, "Botão no painel rápido",
                "Um botão \"DeXperience\" no painel de cima, para abrir a escolha de qualquer lugar.",
                "Adicionar", v -> addTile());
        row(list, "Testar a abertura automática",
                "Simula uma TV sendo conectada: a escolha abre sozinha em 3 segundos. Pode sair do app.",
                "Testar", v -> {
                    if (!Prefs.autoOpen(this)) {
                        Toast.makeText(this, "Ligue \"Abrir sozinho\" primeiro", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    startForegroundService(new Intent(this, WatchService.class).setAction(WatchService.ACTION_TEST));
                    moveTaskToBack(true);
                });

        mFit = row(list, "Experimental: celular no formato da TV ao espelhar",
                "Como o Smart View: ao conectar a TV (sem DeX), a tela do celular fica no formato dela, "
                + "e o app espelhado preenche a TV. Volta ao normal ao desconectar.", "", v -> {
                    ScreenFit.setEnabled(this, !ScreenFit.enabled(this));
                    refresh();
                });
        mFitPerm = row(list, "Permissão para mudar o formato da tela",
                "Só o PC libera, uma vez, com o celular no cabo:\n" + ScreenFit.GRANT_CMD, "Verificar",
                v -> refresh());
        row(list, "Restaurar a tela do celular",
                "Volta a tela ao tamanho normal agora, caso tenha ficado no formato da TV.", "Restaurar",
                v -> new Thread(() -> {
                    boolean ok = ScreenFit.restore(this);
                    runOnUiThread(() -> {
                        Toast.makeText(this, ok ? "Tela restaurada" : "Não consegui (veja o registro abaixo)",
                                Toast.LENGTH_SHORT).show();
                        refresh();
                    });
                }).start());

        list.addView(Ui.text(this, "Teste do controle", 16, Color.WHITE, true));
        mKey = Ui.text(this, "Aperte qualquer botão do controle: ele aparece aqui.", 15, Ui.ACCENT, false);
        mKey.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 16));
        list.addView(mKey);

        list.addView(Ui.text(this, "O que foi detectado (mais recente primeiro)", 16, Color.WHITE, true));
        mLog = Ui.text(this, "", 13, Ui.TEXT_DIM, false);
        mLog.setTypeface(android.graphics.Typeface.MONOSPACE);
        mLog.setPadding(0, Ui.dp(this, 6), 0, 0);
        list.addView(mLog);

        ScrollView scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
        back.requestFocus();
    }

    /** A setting: title and explanation on the left, a button on the right. Returns the button. */
    private TextView row(LinearLayout list, String title, String sub, String button, View.OnClickListener l) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10));
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        text.addView(Ui.text(this, title, 18, Color.WHITE, true));
        text.addView(Ui.text(this, sub, 14, Ui.TEXT_DIM, false));
        r.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView btn = Ui.pill(this, button, l);
        btn.setMinWidth(Ui.dp(this, 170));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(Ui.dp(this, 16), 0, 0, 0);
        r.addView(btn, lp);
        list.addView(r);
        return btn;
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        mAuto.setText(Prefs.autoOpen(this) ? "✓  Ligado" : "Desligado");
        mFit.setText(ScreenFit.enabled(this) ? "✓  Ligado" : "Desligado");
        status(mFitPerm, ScreenFit.hasPermission(this));
        status(mOverlay, Settings.canDrawOverlays(this));
        status(mBattery, ((PowerManager) getSystemService(POWER_SERVICE)).isIgnoringBatteryOptimizations(getPackageName()));
        status(mNotif, getSystemService(android.app.NotificationManager.class).areNotificationsEnabled());
        String log = Prefs.log(this);
        mLog.setText(log.isEmpty() ? "(nada ainda)" : log);
    }

    private void status(TextView btn, boolean ok) {
        String label = String.valueOf(btn.getTag() != null ? btn.getTag() : btn.getText());
        if (btn.getTag() == null) btn.setTag(label);
        btn.setText(ok ? "✓  Permitido" : label);
        btn.setTextColor(ok ? Ui.ACCENT : Color.WHITE);
    }

    private void addTile() {
        if (Build.VERSION.SDK_INT >= 33) {
            StatusBarManager sb = getSystemService(StatusBarManager.class);
            sb.requestAddTileService(new ComponentName(this, HubTileService.class), "DeXperience",
                    Icon.createWithResource(this, R.drawable.ic_tile), getMainExecutor(), result -> { });
        } else {
            Toast.makeText(this, "Abra o painel rápido, toque em editar (lápis) e arraste \"DeXperience\"",
                    Toast.LENGTH_LONG).show();
        }
    }
}
