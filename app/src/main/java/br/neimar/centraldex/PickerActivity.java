package br.neimar.centraldex;

import android.graphics.Color;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;
import java.util.Set;

/** Every installed app: A puts it on (or takes it off) the list being edited. */
public class PickerActivity extends BaseActivity {
    private String mList;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        mList = getIntent().getStringExtra(AppGridActivity.EXTRA_LIST);
        if (mList == null) mList = Apps.GAMES;

        int pad = Ui.dp(this, 24);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, Ui.dp(this, 16), pad, Ui.dp(this, 10));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView done = Ui.pill(this, "✔  Pronto", v -> finish());
        head.addView(done);
        TextView title = Ui.text(this, Apps.GAMES.equals(mList) ? "Escolha os jogos"
                : Apps.CLOSE.equals(mList) ? "Modo jogo: apps para fechar ao abrir um jogo" : "Escolha os apps para assistir",
                24, Color.WHITE, true);
        title.setPadding(Ui.dp(this, 18), 0, 0, 0);
        head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        head.addView(Ui.text(this, "A marca/desmarca • B volta", 14, Ui.TEXT_DIM, false));
        root.addView(head);

        ScrollView scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        GridLayout grid = new GridLayout(this);
        grid.setClipChildren(false);
        int width = getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 48);
        int gap = Ui.dp(this, 6);
        int cols = Math.max(1, width / Ui.dp(this, 300));
        grid.setColumnCount(cols);
        int rowW = width / cols - 2 * gap;

        Set<String> added = Prefs.set(this, mList + "_added"), hidden = Prefs.set(this, mList + "_hidden");
        List<Apps.Entry> all = Apps.launchable(this);
        for (final Apps.Entry e : all) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            int p = Ui.dp(this, 10);
            row.setPadding(p, p, p, p);
            ImageView iv = new ImageView(this);
            iv.setImageDrawable(e.icon(this));
            int s = Ui.dp(this, 44);
            row.addView(iv, new LinearLayout.LayoutParams(s, s));
            TextView l = Ui.text(this, e.label, 16, Color.WHITE, false);
            l.setSingleLine(true);
            l.setEllipsize(TextUtils.TruncateAt.END);
            l.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 8), 0);
            row.addView(l, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            final TextView mark = Ui.text(this, "", 22, Ui.ACCENT, true);
            row.addView(mark);
            final boolean[] on = { Apps.onList(this, mList, e, added, hidden) };
            mark.setText(on[0] ? "✓" : "+");
            mark.setTextColor(on[0] ? Ui.ACCENT : Ui.TEXT_DIM);
            Ui.makeTarget(row, 14);
            row.setOnClickListener(v -> {
                on[0] = !on[0];
                if (on[0]) Prefs.addApp(this, mList, e.pkg);
                else Prefs.removeApp(this, mList, e.pkg);
                mark.setText(on[0] ? "✓" : "+");
                mark.setTextColor(on[0] ? Ui.ACCENT : Ui.TEXT_DIM);
            });
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = rowW;
            lp.setMargins(gap, gap, gap, gap);
            grid.addView(row, lp);
        }
        scroll.addView(grid);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
        (grid.getChildCount() > 0 ? grid.getChildAt(0) : done).requestFocus();
    }
}
