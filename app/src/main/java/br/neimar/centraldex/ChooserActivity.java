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

    private TextView mStatus, mWxBig, mWxSmall;
    private LinearLayout mInfo;
    private TextView mBat, mRam, mDisk, mHelper, mCpu, mGpu;
    private final android.os.Handler mTick = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable mRefresh = new Runnable() {
        @Override public void run() {
            refreshInfo();
            refreshPadState();
            mTick.postDelayed(this, 3000);
        }
    };
    private View mFirst;
    private TextView mPadState;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        sShown = new WeakReference<>(this);
        build();

        java.util.List<String> ask = new java.util.ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                && !Prefs.get(this).getBoolean("asked_notif", false)) {
            Prefs.get(this).edit().putBoolean("asked_notif", true).apply();
            ask.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!Weather.allowed(this) && !Prefs.get(this).getBoolean("asked_location", false)) {
            Prefs.get(this).edit().putBoolean("asked_location", true).apply();
            ask.add(Manifest.permission.ACCESS_COARSE_LOCATION);   // for the weather
        }
        if (!ask.isEmpty()) requestPermissions(ask.toArray(new String[0]), 1);
        WatchService.startIfEnabled(this);
        Apps.preload(this);   // the Jogar / Assistir lists open at once
    }

    /** True on a small screen (the phone itself, Smart View): cards get a fixed size and the page scrolls. */
    private boolean compact() {
        android.content.res.Configuration c = getResources().getConfiguration();
        return c.screenHeightDp < 600 || c.screenWidthDp < 800;
    }

    private void build() {
        boolean compact = compact();
        int pad = Ui.dp(this, compact ? 16 : 28);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, Ui.dp(this, compact ? 12 : 20), pad, Ui.dp(this, 16));

        // Title and clock
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        // The app's icon and name
        LinearLayout brand = new LinearLayout(this);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        android.widget.ImageView logo = new android.widget.ImageView(this);
        logo.setImageDrawable(getApplicationInfo().loadIcon(getPackageManager()));
        int ls = Ui.dp(this, compact ? 34 : 46);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ls, ls);
        llp.setMargins(0, 0, Ui.dp(this, compact ? 10 : 14), 0);
        brand.addView(logo, llp);
        brand.addView(Ui.text(this, "DeXperience", compact ? 22 : 30, Color.WHITE, true));
        head.addView(brand, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        // Weather (where the phone is), then the clock
        LinearLayout wx = new LinearLayout(this);
        wx.setOrientation(LinearLayout.VERTICAL);
        wx.setGravity(Gravity.END);
        wx.setPadding(0, 0, Ui.dp(this, compact ? 12 : 22), 0);
        mWxBig = Ui.text(this, "", compact ? 18 : 24, Color.WHITE, true);
        mWxBig.setGravity(Gravity.END);
        mWxSmall = Ui.text(this, "", compact ? 11 : 13, Ui.TEXT_DIM, false);
        mWxSmall.setGravity(Gravity.END);
        wx.addView(mWxBig);
        wx.addView(mWxSmall);
        head.addView(wx);
        TextClock clock = new TextClock(this);
        clock.setFormat24Hour("HH:mm");
        clock.setFormat12Hour("HH:mm");
        clock.setTextSize(compact ? 22 : 28);
        clock.setTextColor(Ui.TEXT_DIM);
        head.addView(clock);
        root.addView(head);

        mStatus = Ui.text(this, "", compact ? 13 : 15, Ui.ACCENT, false);
        mStatus.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, compact ? 10 : 18));
        root.addView(mStatus);

        // The phone at a glance: battery, memory, storage, and CPU / GPU (through the helper).
        // All chips the same width, one line each.
        mInfo = new LinearLayout(this);
        mInfo.setOrientation(LinearLayout.VERTICAL);
        mInfo.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), Ui.dp(this, 8));
        LinearLayout r1 = chipRow(), r2 = getResources().getConfiguration().screenWidthDp < 700 ? chipRow() : r1;
        mBat = chip(r1); mRam = chip(r1); mDisk = chip(r1); mHelper = chip(r2); mCpu = chip(r2); mGpu = chip(r2);
        mCpu.setVisibility(View.INVISIBLE);
        mGpu.setVisibility(View.INVISIBLE);
        root.addView(mInfo);

        // The four choices: one row on a TV, 2 x 2 on a small screen
        LinearLayout cards = new LinearLayout(this);
        cards.setOrientation(LinearLayout.VERTICAL);
        boolean grid = getResources().getConfiguration().screenWidthDp < 700;
        LinearLayout row = new LinearLayout(this);
        mFirst = addCard(row, compact, "🎮", "Jogar", "Seus jogos, prontos\npara o controle",
                v -> openGrid(Apps.GAMES));
        addCard(row, compact, "📺", "Assistir", "Netflix, YouTube\ne outros", v -> openGrid(Apps.TV));
        LinearLayout row2 = row;
        if (grid) {
            cards.addView(row);
            row2 = new LinearLayout(this);
        }
        addCard(row2, compact, "💻", "Trabalhar", "Área de trabalho\ndo Samsung DeX", v -> chooseDesktop());
        addCard(row2, compact, "📱", "Espelhar", "A tela do celular\nna TV", v -> chooseMirror());
        cards.addView(row2, compact
                ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        root.addView(cards, compact
                ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // Footer
        LinearLayout foot = new LinearLayout(this);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        foot.setPadding(0, Ui.dp(this, compact ? 10 : 18), 0, 0);
        View hint = Ui.text(this, compact ? "" : "Controle: A escolhe • B volta    Teclado: setas e Enter    Mouse: clique",
                14, Ui.TEXT_DIM, false);
        foot.addView(hint, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        // Something still changed on the controller (left a game without L3+R3)? Say so, with a way back.
        mPadState = Ui.pill(this, "", v -> {
            GameSession.reset(this);
            android.widget.Toast.makeText(this, "Controle e mouse de volta ao normal", android.widget.Toast.LENGTH_SHORT).show();
            v.postDelayed(this::refreshPadState, 600);
        });
        mPadState.setTextColor(WARN);
        mPadState.setVisibility(View.GONE);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.setMargins(0, 0, Ui.dp(this, 12), 0);
        foot.addView(mPadState, slp);
        TextView padPill = Ui.pill(this, "📱  Controle na tela", v -> VirtualPad.toggle(this));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.setMargins(0, 0, Ui.dp(this, 12), 0);
        foot.addView(padPill, plp);
        foot.addView(Ui.pill(this, "⚙  Configurações",
                v -> startActivity(new Intent(this, SettingsActivity.class))));
        root.addView(foot);

        // On a small screen everything scrolls with the finger
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(root, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(scroll);
        mBuiltCompact = compact;
        mBuiltWidth = getResources().getConfiguration().screenWidthDp;
        mFirst.requestFocus();
    }

    private boolean mBuiltCompact;
    private int mBuiltWidth;

    @Override
    public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        // Smart View or a new screen changes the size: lay the page out again
        if (compact() != mBuiltCompact || (c.screenWidthDp < 700) != (mBuiltWidth < 700)) {
            build();
            refreshStatus();
            refreshInfo();
            Weather.get(this, (big, small) -> { mWxBig.setText(big); mWxSmall.setText(small); });
        }
    }

    private LinearLayout chipRow() {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, Ui.dp(this, 6));
        mInfo.addView(r, lp);
        return r;
    }

    private View addCard(LinearLayout row, boolean compact, String emoji, String title, String sub, View.OnClickListener l) {
        View c = Ui.card(this, emoji, title, sub, l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                compact ? Ui.dp(this, 190) : ViewGroup.LayoutParams.MATCH_PARENT, 1);
        int m = Ui.dp(this, compact ? 6 : 10);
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
        refreshPadState();
        Weather.get(this, (big, small) -> { mWxBig.setText(big); mWxSmall.setText(small); });
        mTick.post(mRefresh);
    }

    @Override
    protected void onPause() {
        mTick.removeCallbacks(mRefresh);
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

    private void refreshPadState() {
        if (mPadState == null) return;
        String on = GameSession.active(this);
        if (on == null) {
            if (mPadState.hasFocus()) mFirst.requestFocus();
            mPadState.setVisibility(View.GONE);
        } else {
            mPadState.setText("⚠  " + on + "  •  Desfazer");
            mPadState.setVisibility(View.VISIBLE);
        }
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

    private TextView chip(LinearLayout row) {
        TextView t = Ui.text(this, "", 14, Ui.TEXT_DIM, false);
        t.setMaxLines(1);
        t.setGravity(Gravity.CENTER);
        t.setAutoSizeTextTypeUniformWithConfiguration(9, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(0x1FFFFFFF);
        bg.setCornerRadius(Ui.dp(this, 14));
        t.setBackground(bg);
        t.setPadding(Ui.dp(this, 12), Ui.dp(this, 5), Ui.dp(this, 12), Ui.dp(this, 5));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 30), 1);
        lp.setMargins(Ui.dp(this, 3), 0, Ui.dp(this, 3), 0);
        row.addView(t, lp);
        return t;
    }

    private static final int WARN = 0xFFFFB74D, HOT = 0xFFFF6E6E, GOOD = 0xFF81C784;

    private static void put(TextView t, String s, int color) {
        t.setText(s);
        t.setTextColor(color);
    }

    private void refreshInfo() {
        // Battery
        Intent b = registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b != null) {
            int lvl = b.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) * 100
                    / Math.max(1, b.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100));
            float temp = b.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;
            int plug = b.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0);
            put(mBat, (plug != 0 ? "⚡ " : "🔋 ") + lvl + "% · " + Math.round(temp) + "°C",
                    temp >= 42 ? HOT : temp >= 38 || (lvl <= 20 && plug == 0) ? WARN : Ui.TEXT_DIM);
        }
        // Memory
        android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
        android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        float total = mi.totalMem / 1073741824f, used = (mi.totalMem - mi.availMem) / 1073741824f;
        put(mRam, String.format(java.util.Locale.getDefault(), "🧠 RAM %.1f/%.0f GB", used, total),
                mi.lowMemory ? HOT : used / total > 0.85f ? WARN : Ui.TEXT_DIM);
        // Storage
        android.os.StatFs fs = new android.os.StatFs(android.os.Environment.getDataDirectory().getPath());
        float free = fs.getAvailableBytes() / 1e9f, all = fs.getTotalBytes() / 1e9f;
        put(mDisk, String.format(java.util.Locale.getDefault(), "💾 %.0f GB livres", free, all),
                free < 5 ? HOT : free < 15 ? WARN : Ui.TEXT_DIM);
        // The helper: is it running?
        HelperLink.check(on -> {
            if (isFinishing()) return;
            put(mHelper, on ? "🛠 Ajudante ligado" : "🛠 Ajudante desligado", on ? GOOD : WARN);
            if (!on) {
                mCpu.setVisibility(View.INVISIBLE);
                mGpu.setVisibility(View.INVISIBLE);
            }
        });
        // CPU / GPU: only the helper can read them
        HelperLink.stats(this, (cpuT, gpuT, cpuL, gpuL, skin) -> {
            if (cpuT < 0 && cpuL < 0) return;
            mCpu.setVisibility(View.VISIBLE);
            mGpu.setVisibility(View.VISIBLE);
            put(mCpu, "⚙️ CPU " + (cpuL >= 0 ? cpuL + "% · " : "") + cpuT + "°C",
                    cpuT >= 80 || skin >= 42 ? HOT : cpuT >= 65 ? WARN : Ui.TEXT_DIM);
            put(mGpu, "🎮 GPU " + (gpuL >= 0 ? gpuL + "% · " : "") + gpuT + "°C",
                    gpuT >= 80 ? HOT : gpuT >= 65 ? WARN : Ui.TEXT_DIM);
        });
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (Weather.allowed(this))
            Weather.get(this, (big, small) -> { mWxBig.setText(big); mWxSmall.setText(small); });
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
