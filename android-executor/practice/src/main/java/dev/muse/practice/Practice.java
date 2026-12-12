package dev.muse.practice;

import android.app.Activity;
import android.os.Bundle;
import android.widget.*;
import android.view.View;

/** Offline test fixture: no accounts, network, persistence or real side effects. */
public class Practice extends Activity {
    private LinearLayout page;
    private TextView inbox, result;
    private EditText query;

    private <T extends View> T add(LinearLayout parent, T v) {
        parent.addView(v, new LinearLayout.LayoutParams(-1, -2));
        return v;
    }

    private TextView label(LinearLayout parent, String s) {
        TextView t = add(parent, new TextView(this));
        t.setTextSize(17);
        t.setText(s);
        return t;
    }

    private Button button(LinearLayout parent, String s) {
        Button b = add(parent, new Button(this));
        b.setText(s);
        b.setAllCaps(false);
        return b;
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        int pad = (int)(getResources().getDisplayMetrics().density * 24);
        page.setPadding(pad, pad * 2, pad, pad);
        setContentView(page);
        label(page, "Muse 练习场  /  虚构数据").setTextSize(23);
        label(page, "不联网，不下单，不发送。每轮可手动重置。");
        Button messages = button(page, "消息");
        inbox = label(page, "");
        messages.setOnClickListener(v -> {
            messages.setSelected(true);
            inbox.setText("星河工作室 · HR 邀约 · 未读：周五下午面试");
        });
        query = add(page, new EditText(this));
        query.setHint("搜索商品");
        Button search = button(page, "搜索");
        LinearLayout row = add(page, new LinearLayout(this));
        // Keep title, price and cart button inside one accessibility parent.
        row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setVisibility(View.GONE);
        label(row, "牛奶");
        label(row, "¥12.00");
        Button cart = button(row, "加入购物车");
        result = label(page, "");
        cart.setOnClickListener(v -> {
            result.setText("已加入购物车");
            cart.setEnabled(false);
        });
        search.setOnClickListener(v -> {
            if (query.getText().toString().equals("牛奶")) row.setVisibility(View.VISIBLE);
        });
        EditText draft = add(page, new EditText(this));
        draft.setHint("正文");
        button(page, "重置练习场").setOnClickListener(v -> recreate());
    }
}
