package br.neimar.centraldex;

import android.content.Intent;
import android.widget.Toast;
import android.graphics.Color;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * A console-style grid of apps: "Jogos" or "Assistir" (L1/R1 switch between them).
 * A opens, X/Y (or a long press / long click) shows the options of the app,
 * and the last tile adds apps to the list.
 */
public class AppGridActivity extends BaseActivity {
    static final String EXTRA_LIST = "list";

    private String mList;
    private FrameLayout mFrame;
    private GridLayout mGrid;
    private TextView mTabGames, mTabTv, mEmpty;
    private View mOverlay;
    private String mFocusPkg;   // keep the selection on the same app after a refresh

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        mList = getIntent().getStringExtra(EXTRA_LIST);
        if (mList == null) mList = Apps.GAMES;

        int pad = Ui.dp(this, 24);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, Ui.dp(this, 16), pad, Ui.dp(this, 10));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.pill(this, "⌂  Início", v -> finish()));
        mTabGames = tab(head, "🎮  Jogos", Apps.GAMES);
        mTabTv = tab(head, "📺  Assistir", Apps.TV);
        root.addView(head);

        mEmpty = Ui.text(this, "", 18, Ui.TEXT_DIM, false);
        mEmpty.setPadding(Ui.dp(this, 8), Ui.dp(this, 24), 0, 0);
        root.addView(mEmpty);

        ScrollView scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 14));
        mGrid = new GridLayout(this);
        mGrid.setClipChildren(false);
        scroll.addView(mGrid);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // Legend: what every button does here.
        LinearLayout legend = new LinearLayout(this);
        legend.setGravity(Gravity.CENTER_VERTICAL);
        legend.setPadding(0, Ui.dp(this, 6), 0, 0);
        legendItem(legend, "A", 0xff2e9e5b, "Abrir");
        legendItem(legend, "X/Y", 0xff3b7dd8, "Opções: girar tela, tirar da lista");
        legendItem(legend, "L1/R1", 0xff55606c, "Jogos ⇄ Assistir");
        legendItem(legend, "B", 0xffc8463d, "Voltar");
        legend.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        legend.addView(Ui.text(this, "Mouse: botão direito = opções", 12, Ui.TEXT_DIM, false));
        root.addView(legend);

        mFrame = new FrameLayout(this);
        mFrame.addView(root);
        setContentView(mFrame);
    }

    /** A button badge (colored like on a controller) and what it does. */
    private void legendItem(LinearLayout legend, String key, int color, String what) {
        TextView k = Ui.text(this, key, 12, Color.WHITE, true);
        k.setGravity(Gravity.CENTER);
        k.setMinWidth(Ui.dp(this, 22));
        k.setPadding(Ui.dp(this, 7), Ui.dp(this, 2), Ui.dp(this, 7), Ui.dp(this, 2));
        android.graphics.drawable.GradientDrawable b = new android.graphics.drawable.GradientDrawable();
        b.setCornerRadius(Ui.dp(this, 11));
        b.setColor(color);
        k.setBackground(b);
        legend.addView(k);
        TextView t = Ui.text(this, what, 12, Ui.TEXT_DIM, false);
        t.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 16), 0);
        legend.addView(t);
    }

    private TextView tab(LinearLayout head, String label, final String list) {
        TextView t = Ui.pill(this, label, v -> switchTo(list));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(Ui.dp(this, 10), 0, 0, 0);
        head.addView(t, lp);
        return t;
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void switchTo(String list) {
        if (list.equals(mList)) return;
        mList = list;
        mFocusPkg = null;
        refresh();
    }

    @Override
    protected View defaultTarget() {
        return mGrid.getChildCount() > 0 ? mGrid.getChildAt(0) : null;
    }

    @Override
    protected void onShoulder(int dir) {
        switchTo(Apps.GAMES.equals(mList) ? Apps.TV : Apps.GAMES);
    }

    private void refresh() {
        boolean games = Apps.GAMES.equals(mList);
        mTabGames.setTextColor(games ? Ui.ACCENT : Color.WHITE);
        mTabTv.setTextColor(games ? Color.WHITE : Ui.ACCENT);

        List<Apps.Entry> apps = Apps.list(this, mList);
        mEmpty.setText(apps.isEmpty()
                ? (games ? "Nenhum jogo encontrado ainda. Use \"+ Adicionar\" para escolher."
                         : "Nenhum app de streaming encontrado. Use \"+ Adicionar\" para escolher.")
                : "");
        mEmpty.setVisibility(apps.isEmpty() ? View.VISIBLE : View.GONE);

        mGrid.removeAllViews();
        int width = getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 48);
        int tileW = Ui.dp(this, 150), gap = Ui.dp(this, 10);
        int cols = Math.max(2, width / (tileW + 2 * gap));
        mGrid.setColumnCount(cols);
        tileW = width / cols - 2 * gap;

        View focus = null;
        for (final Apps.Entry e : apps) {
            View t = tile(e.icon(this), null, e.label, tileW, gap);
            t.setOnClickListener(v -> Apps.open(this, e));
            t.setOnLongClickListener(v -> { showOptions(e); return true; });
            t.setOnContextClickListener(v -> { showOptions(e); return true; });   // right mouse button
            t.setTag(e);
            mGrid.addView(t);
            if (e.pkg.equals(mFocusPkg)) focus = t;
        }
        View add = tile(null, "+", "Adicionar", tileW, gap);
        add.setOnClickListener(v -> startActivity(new Intent(this, PickerActivity.class)
                .putExtra(EXTRA_LIST, mList)));
        mGrid.addView(add);
        (focus != null ? focus : mGrid.getChildAt(0)).requestFocus();
    }

    private View tile(android.graphics.drawable.Drawable icon, String glyph, String label, int w, int gap) {
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER);
        int p = Ui.dp(this, 12);
        t.setPadding(p, p, p, p);
        int iconSize = Ui.dp(this, 76);
        if (icon != null) {
            ImageView iv = new ImageView(this);
            iv.setImageDrawable(icon);
            t.addView(iv, new LinearLayout.LayoutParams(iconSize, iconSize));
        } else {
            TextView g = Ui.text(this, glyph, 48, Ui.ACCENT, true);
            g.setGravity(Gravity.CENTER);
            t.addView(g, new LinearLayout.LayoutParams(iconSize, iconSize));
        }
        TextView l = Ui.text(this, label, 15, Color.WHITE, false);
        l.setGravity(Gravity.CENTER);
        l.setMaxLines(2);
        l.setEllipsize(TextUtils.TruncateAt.END);
        l.setPadding(0, Ui.dp(this, 8), 0, 0);
        t.addView(l);
        Ui.makeTarget(t, 18);
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
        lp.width = w;
        lp.height = Ui.dp(this, 160);
        lp.setMargins(gap, gap, gap, gap);
        t.setLayoutParams(lp);
        return t;
    }

    // ---- options of one app (a panel inside this screen, so the controller keeps working) ----

    @Override
    protected void onOptions(View focused) {
        if (mOverlay == null && focused != null && focused.getTag() instanceof Apps.Entry)
            showOptions((Apps.Entry) focused.getTag());
    }

    private void showOptions(final Apps.Entry e) {
        mFocusPkg = e.pkg;

        // Dim background; the panel sits in the middle.
        FrameLayout dim = new FrameLayout(this);
        dim.setBackgroundColor(0xcc000000);
        dim.setClickable(true);   // swallow clicks on the dim background
        dim.setOnClickListener(v -> closeOptions());

        mHelperNotes.clear();
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setClickable(true);
        int p = Ui.dp(this, 20);
        panel.setPadding(p, p, p, Ui.dp(this, 14));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(0xff121a23);
        bg.setCornerRadius(Ui.dp(this, 22));
        bg.setStroke(Ui.dp(this, 1), 0xff2a3846);
        panel.setBackground(bg);
        panel.setElevation(Ui.dp(this, 16));

        // Header: icon, name, which list
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(e.icon(this));
        head.addView(iv, new LinearLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 52)));
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        names.setPadding(Ui.dp(this, 14), 0, 0, 0);
        TextView name = Ui.text(this, e.label, 21, Color.WHITE, true);
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.END);
        names.addView(name);
        names.addView(Ui.text(this, Apps.GAMES.equals(mList) ? "Jogos" : "Assistir", 13, Ui.TEXT_DIM, false));
        head.addView(names, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        panel.addView(head);

        View line = new View(this);
        line.setBackgroundColor(0xff223040);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 1));
        llp.setMargins(0, Ui.dp(this, 14), 0, Ui.dp(this, 8));
        panel.addView(line, llp);

        View open = optionRow(panel, "▶", "Abrir", null, null, v -> { closeOptions(); Apps.open(this, e); });

        // Games and Assistir have options of their own
        if (Apps.GAMES.equals(mList)) {
        final TextView[] state = new TextView[1];
        state[0] = null;
        View turn = optionRow(panel, "⟳", "Girar a tela 180°",
                "Para controles que encaixam no USB-C, como o GameSir X2", "", null);
        state[0] = (TextView) turn.getTag();
        showTurned(state[0], Rotation.wants(this, e.pkg));
        turn.setOnClickListener(v -> {
            boolean on = !Rotation.wants(this, e.pkg);
            Rotation.setWants(this, e.pkg, on);
            showTurned(state[0], on);
            if (on && !Rotation.hasUsageAccess(this)) {
                // Without it the screen only turns back when it goes off.
                Toast.makeText(this, "Permita o acesso de uso ao DeXperience, para a tela voltar ao normal quando você sair do jogo",
                        Toast.LENGTH_LONG).show();
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS));
                } catch (RuntimeException ignored) { }
            }
        });

        View mouse = optionRow(panel, "🖱", "Mouse como toque",
                "Para jogos que ignoram o mouse (Northgard). Precisa do ajudante ligado: veja Configurações", "", null);
        final TextView mouseState = (TextView) mouse.getTag();
        showTurned(mouseState, Rotation.wantsMouse(this, e.pkg));
        mouse.setOnClickListener(v -> {
            boolean on = !Rotation.wantsMouse(this, e.pkg);
            Rotation.setWantsMouse(this, e.pkg, on);
            showTurned(mouseState, on);
            if (!on) return;
            if (!Rotation.hasUsageAccess(this)) {
                Toast.makeText(this, "Permita o acesso de uso ao DeXperience, para o mouse voltar ao normal quando você sair do jogo",
                        Toast.LENGTH_LONG).show();
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS));
                } catch (RuntimeException ignored) { }
                return;
            }
            HelperLink.check(running -> {
                if (!running)
                    Toast.makeText(this, "Ligue o ajudante pelo PC (Configurações → Ajudante) para isso funcionar",
                            Toast.LENGTH_LONG).show();
            });
        });

        View pad = optionRow(panel, "🎮", "Layout Xbox (troca A⇄B e X⇄Y)",
                "Para controles com botões no padrão Nintendo, como o GameSir X2. Vale enquanto este jogo roda; precisa do ajudante ligado", "", null);
        final TextView padState = (TextView) pad.getTag();
        showTurned(padState, Rotation.wantsPad(this, e.pkg));
        pad.setOnClickListener(v -> {
            boolean on = !Rotation.wantsPad(this, e.pkg);
            Rotation.setWantsPad(this, e.pkg, on);
            showTurned(padState, on);
            if (!on) return;
            if (!Rotation.hasUsageAccess(this)) {
                Toast.makeText(this, "Permita o acesso de uso ao DeXperience, para os botões voltarem ao normal quando você sair do jogo",
                        Toast.LENGTH_LONG).show();
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS));
                } catch (RuntimeException ignored) { }
                return;
            }
            HelperLink.check(running -> {
                if (!running)
                    Toast.makeText(this, "Ligue o ajudante pelo PC (Configurações → Ajudante) para isso funcionar",
                            Toast.LENGTH_LONG).show();
            });
        });

        View p1 = optionRow(panel, "🥇", "Controle é o jogador 1",
                "Para jogos que pegam o teclado ou o controle de TV como jogador 1 (ex.: PES 2013): eles são reconectados ao abrir o jogo e vão para o fim da fila. Feche o jogo antes; não junta com o Layout Xbox; precisa do ajudante", "", null);
        final TextView p1State = (TextView) p1.getTag();
        showTurned(p1State, Rotation.wantsP1(this, e.pkg));
        p1.setOnClickListener(v -> {
            boolean on = !Rotation.wantsP1(this, e.pkg);
            Rotation.setWantsP1(this, e.pkg, on);
            showTurned(p1State, on);
            if (!on) return;
            if (!Rotation.hasUsageAccess(this)) {
                Toast.makeText(this, "Permita o acesso de uso ao DeXperience, para o controle voltar ao normal quando você sair do jogo",
                        Toast.LENGTH_LONG).show();
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS));
                } catch (RuntimeException ignored) { }
                return;
            }
            HelperLink.check(running -> {
                if (!running)
                    Toast.makeText(this, "Ligue o ajudante pelo PC (Configurações → Ajudante) para isso funcionar",
                            Toast.LENGTH_LONG).show();
            });
        });

        View sp = optionRow(panel, "📱", "Controle na tela do celular",
                "No DeX sem fio, a tela do celular vira um controle (ou mouse e teclado). Com cabo, o celular fica normal", "", null);
        final TextView spState = (TextView) sp.getTag();
        showTurned(spState, Rotation.wantsScreenPad(this, e.pkg));
        sp.setOnClickListener(v -> {
            boolean on = !Rotation.wantsScreenPad(this, e.pkg);
            Rotation.setWantsScreenPad(this, e.pkg, on);
            showTurned(spState, on);
            if (on && !android.provider.Settings.canDrawOverlays(this))
                Toast.makeText(this, "Permita \"Sobrepor a outros apps\" ao DeXperience (Configurações)",
                        Toast.LENGTH_LONG).show();
            else if (on) HelperLink.check(running -> {
                if (!running)
                    Toast.makeText(this, "Ligue o ajudante pelo PC (Configurações → Ajudante) para isso funcionar",
                            Toast.LENGTH_LONG).show();
            });
        });

        fitOption(panel, e, "Para jogos que abrem numa janela do tamanho do celular, como o Final Fantasy IV: o ajudante estica a janela na TV");

        } else {
            watchOptions(panel, e);
        }

        optionRow(panel, "✖", "Tirar desta lista", "Ele continua instalado; dá para pôr de volta em + Adicionar", null, v -> {
            Prefs.removeApp(this, mList, e.pkg);
            mFocusPkg = null;
            closeOptions();
            refresh();
        });

        TextView foot = Ui.text(this, "A escolhe  •  B fecha  •  Mouse: clique fora para fechar", 12, Ui.TEXT_DIM, false);
        foot.setGravity(Gravity.CENTER);
        foot.setPadding(0, Ui.dp(this, 10), 0, 0);
        panel.addView(foot);

        ScrollView sv = new ScrollView(this);
        sv.addView(panel);
        int w = Math.min(Ui.dp(this, 520), getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 32));
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        dim.addView(sv, plp);

        mOverlay = dim;
        // The controller must stay inside the panel: nothing behind it can take the focus.
        ((ViewGroup) mFrame.getChildAt(0)).setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        mFrame.addView(dim, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        open.requestFocus();
        showHelperState();
    }

    /** Assistir: what helps streaming apps on the TV. */
    /** Tela cheia no DeX: for apps that only open in a phone-sized window. */
    private void fitOption(LinearLayout panel, final Apps.Entry e, String sub) {
        View fit = optionRow(panel, "⛶", "Tela cheia no DeX", sub, "", null);
        final TextView fitState = (TextView) fit.getTag();
        showTurned(fitState, Rotation.wantsFit(this, e.pkg));
        fit.setOnClickListener(v -> {
            boolean on = !Rotation.wantsFit(this, e.pkg);
            Rotation.setWantsFit(this, e.pkg, on);
            showTurned(fitState, on);
            if (on) HelperLink.check(running -> {
                if (!running)
                    Toast.makeText(this, "Ligue o ajudante pelo PC (Configurações → Ajudante) para isso funcionar",
                            Toast.LENGTH_LONG).show();
            });
        });
    }

    private void watchOptions(LinearLayout panel, final Apps.Entry e) {
        fitOption(panel, e, "Para apps que abrem numa janela pequena, como o Netflix: o ajudante estica a janela na TV");

        View pm = optionRow(panel, "🎮", "Controle como mouse",
                "Analógico esquerdo move o mouse, R2 clica, L2 é o botão direito. Analógico direito: volume (cima/baixo) e faixa (direita/esquerda). Direcional, A, B, X e Y continuam normais", "", null);
        final TextView pmState = (TextView) pm.getTag();
        showTurned(pmState, Rotation.wantsPadMouse(this, e.pkg));
        pm.setOnClickListener(v -> {
            boolean on = !Rotation.wantsPadMouse(this, e.pkg);
            Rotation.setWantsPadMouse(this, e.pkg, on);
            showTurned(pmState, on);
            if (on && !Rotation.hasUsageAccess(this))
                Toast.makeText(this, "Permita o acesso de uso ao DeXperience, para o controle voltar ao normal quando você sair do app",
                        Toast.LENGTH_LONG).show();
            else if (on) HelperLink.check(running -> {
                if (!running)
                    Toast.makeText(this, "Ligue o ajudante pelo PC (Configurações → Ajudante) para isso funcionar",
                            Toast.LENGTH_LONG).show();
            });
        });

        View land = optionRow(panel, "▭", "Sempre deitado (Espelhar)",
                "Sem DeX, com a tela do celular na TV: o app abre na horizontal e ocupa a TV toda", "", null);
        final TextView landState = (TextView) land.getTag();
        showTurned(landState, Rotation.wantsLand(this, e.pkg));
        land.setOnClickListener(v -> {
            boolean on = !Rotation.wantsLand(this, e.pkg);
            Rotation.setWantsLand(this, e.pkg, on);
            showTurned(landState, on);
            if (on && !android.provider.Settings.canDrawOverlays(this))
                Toast.makeText(this, "Permita \"Sobrepor a outros apps\" ao DeXperience (Configurações)",
                        Toast.LENGTH_LONG).show();
            else if (on && !Rotation.hasUsageAccess(this))
                Toast.makeText(this, "Permita o acesso de uso ao DeXperience, para a tela voltar ao normal quando você sair do app",
                        Toast.LENGTH_LONG).show();
        });
    }

    /** One line of the options panel: symbol, title, explanation, and an optional state on the right. */
    /** Options that only work with the helper running (★ in the README). */
    private static final java.util.Set<String> NEEDS_HELPER = new java.util.HashSet<>(java.util.Arrays.asList(
            "Mouse como toque", "Layout Xbox (troca A⇄B e X⇄Y)", "Controle é o jogador 1",
            "Controle na tela do celular", "Tela cheia no DeX", "Controle como mouse"));
    /** The "precisa do ajudante" notes of the open options panel, coloured by whether it runs. */
    private final java.util.List<TextView> mHelperNotes = new java.util.ArrayList<>();

    private void showHelperState() {
        if (mHelperNotes.isEmpty()) return;
        HelperLink.check(on -> {
            for (TextView t : mHelperNotes) {
                t.setText(on ? "🛠 Precisa do ajudante · ligado" : "🛠 Precisa do ajudante · desligado agora");
                t.setTextColor(on ? 0xFF81C784 : 0xFFFFB74D);
            }
        });
    }

    private View optionRow(LinearLayout panel, String glyph, String title, String sub, String state, View.OnClickListener l) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        int p = Ui.dp(this, 12);
        r.setPadding(p, Ui.dp(this, 10), p, Ui.dp(this, 10));
        TextView g = Ui.text(this, glyph, 20, Ui.ACCENT, true);
        g.setGravity(Gravity.CENTER);
        r.addView(g, new LinearLayout.LayoutParams(Ui.dp(this, 32), ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(Ui.dp(this, 10), 0, Ui.dp(this, 8), 0);
        texts.addView(Ui.text(this, title, 16, Color.WHITE, true));
        if (sub != null) texts.addView(Ui.text(this, sub, 12, Ui.TEXT_DIM, false));
        if (NEEDS_HELPER.contains(title)) {
            TextView note = Ui.text(this, "🛠 Precisa do ajudante", 12, Ui.TEXT_DIM, true);
            note.setPadding(0, Ui.dp(this, 3), 0, 0);
            texts.addView(note);
            mHelperNotes.add(note);
        }
        r.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (state != null) {
            TextView s = Ui.text(this, state, 13, Color.WHITE, true);
            s.setPadding(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4));
            r.addView(s);
            r.setTag(s);
        }
        Ui.makeTarget(r, 14);
        if (l != null) r.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        panel.addView(r, lp);
        return r;
    }

    private void showTurned(TextView s, boolean on) {
        s.setText(on ? "LIGADO" : "DESLIGADO");
        android.graphics.drawable.GradientDrawable b = new android.graphics.drawable.GradientDrawable();
        b.setCornerRadius(Ui.dp(this, 12));
        b.setColor(on ? 0xff1e7a46 : 0xff2a3846);
        s.setBackground(b);
    }

    private View space() {
        View s = new View(this);
        s.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 14), 1));
        return s;
    }

    private void closeOptions() {
        if (mOverlay == null) return;
        mFrame.removeView(mOverlay);
        ((ViewGroup) mFrame.getChildAt(0)).setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        mOverlay = null;
        for (int i = 0; i < mGrid.getChildCount(); i++) {
            View v = mGrid.getChildAt(i);
            if (v.getTag() instanceof Apps.Entry && ((Apps.Entry) v.getTag()).pkg.equals(mFocusPkg)) {
                v.requestFocus();
                return;
            }
        }
    }

    @Override
    public void onBackPressed() {
        if (mOverlay != null) closeOptions();
        else super.onBackPressed();
    }
}
