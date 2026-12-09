package br.neimar.centraldex;

import android.content.Intent;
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
        head.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        TextView hint = Ui.text(this, "A abre • Y opções • L1/R1 troca • B volta", 14, Ui.TEXT_DIM, false);
        head.addView(hint);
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

        mFrame = new FrameLayout(this);
        mFrame.addView(root);
        setContentView(mFrame);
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
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(0xdd000000);
        box.setClickable(true);   // swallow clicks on the dim background
        box.addView(Ui.text(this, e.label, 24, Color.WHITE, true));
        LinearLayout row = new LinearLayout(this);
        row.setPadding(0, Ui.dp(this, 20), 0, 0);
        TextView open = Ui.pill(this, "▶  Abrir", v -> { closeOptions(); Apps.open(this, e); });
        row.addView(open);
        row.addView(space());
        row.addView(Ui.pill(this, "✖  Tirar desta lista", v -> {
            Prefs.removeApp(this, mList, e.pkg);
            mFocusPkg = null;
            closeOptions();
            refresh();
        }));
        row.addView(space());
        row.addView(Ui.pill(this, "Cancelar", v -> closeOptions()));
        box.addView(row);
        mOverlay = box;
        mFrame.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        open.requestFocus();
    }

    private View space() {
        View s = new View(this);
        s.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 14), 1));
        return s;
    }

    private void closeOptions() {
        if (mOverlay == null) return;
        mFrame.removeView(mOverlay);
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
