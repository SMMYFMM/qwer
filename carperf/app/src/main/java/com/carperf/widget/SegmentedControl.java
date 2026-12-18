package com.carperf.widget;

import android.content.Context;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.carperf.R;

/** 胶囊分段选择器。 */
public class SegmentedControl extends LinearLayout {

    public interface OnSelectListener {
        void onSelected(int index);
    }

    private String[] labels = new String[0];
    private int selected = 0;
    private OnSelectListener listener;

    public SegmentedControl(Context context) {
        this(context, null);
    }

    public SegmentedControl(Context context, AttributeSet attrs) {
        super(context, attrs);
        setOrientation(HORIZONTAL);
        setBackgroundResource(R.drawable.bg_seg_container);
        int p = dp(3);
        setPadding(p, p, p, p);
    }

    public void setOptions(String[] options) {
        this.labels = options == null ? new String[0] : options;
        if (selected >= labels.length) {
            selected = 0;
        }
        rebuild();
    }

    public void setSelectedIndex(int index) {
        if (index < 0 || index >= labels.length) {
            return;
        }
        selected = index;
        updateChildren();
    }

    public int getSelectedIndex() {
        return selected;
    }

    public void setOnSelectListener(OnSelectListener l) {
        listener = l;
    }

    private void rebuild() {
        removeAllViews();
        for (int i = 0; i < labels.length; i++) {
            TextView tv = new TextView(getContext());
            tv.setText(labels[i]);
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(12f);
            tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            tv.setPadding(dp(7), dp(6), dp(7), dp(6));
            tv.setSingleLine(true);
            final int idx = i;
            tv.setOnClickListener(v -> {
                if (selected != idx) {
                    selected = idx;
                    updateChildren();
                    if (listener != null) {
                        listener.onSelected(idx);
                    }
                }
            });
            LayoutParams lp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) {
                lp.setMarginStart(dp(2));
            }
            addView(tv, lp);
        }
        updateChildren();
    }

    private void updateChildren() {
        for (int i = 0; i < getChildCount(); i++) {
            TextView tv = (TextView) getChildAt(i);
            boolean sel = i == selected;
            if (sel) {
                tv.setBackgroundResource(R.drawable.bg_seg_selected);
                tv.setTextColor(getContext().getColor(R.color.cyan_bright));
            } else {
                tv.setBackground(null);
                tv.setTextColor(getContext().getColor(R.color.text_dim));
            }
        }
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
