package app.buddy.assistant;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static app.buddy.assistant.Ui.*;

final class ConversationLookup {
    private ConversationLookup() {}

    static void show(Activity activity, Sessions.Session chat, Consumer<Sessions.Msg> onFind) {
        LinearLayout content = column(activity);
        content.setPaddingRelative(dp(activity, 16), dp(activity, 8), dp(activity, 16), 0);
        EditText query = new EditText(activity);
        query.setSingleLine(true);
        query.setTextColor(TEXT);
        query.setHintTextColor(MUTED);
        query.setHint(R.string.chat_lookup_query);
        query.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_ACTION_SEARCH);
        content.addView(query, full());

        CheckBox starred = new CheckBox(activity);
        starred.setTextColor(TEXT);
        starred.setText(R.string.chat_lookup_starred);
        content.addView(starred, wrap());

        FrameLayout results = new FrameLayout(activity);
        TextView empty = text(activity, activity.getString(R.string.chat_lookup_prompt), 14, MUTED);
        empty.setGravity(Gravity.CENTER);
        results.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        ListView list = new ListView(activity);
        results.addView(list, new FrameLayout.LayoutParams(-1, -1));
        list.setEmptyView(empty);
        int resultHeight = Math.min(420, Math.max(120, activity.getResources().getConfiguration().screenHeightDp / 2));
        content.addView(results, new LinearLayout.LayoutParams(-1, dp(activity, resultHeight)));

        List<Sessions.Msg> matches = new ArrayList<>();
        BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return matches.size(); }
            @Override public Object getItem(int i) { return matches.get(i); }
            @Override public long getItemId(int i) { return i; }

            @Override public View getView(int i, View row, ViewGroup parent) {
                Sessions.Msg message = matches.get(i);
                TextView item = row instanceof TextView ? (TextView) row : text(activity, "", 14, TEXT);
                item.setPaddingRelative(dp(activity, 10), dp(activity, 10), dp(activity, 10), dp(activity, 10));
                item.setMaxLines(4);
                item.setEllipsize(android.text.TextUtils.TruncateAt.END);
                String label = activity.getString(message.kind == Bubble.Kind.USER
                        ? R.string.chat_lookup_you : R.string.chat_lookup_buddy);
                item.setText(label + (message.starred ? "  ★" : "") + "\n"
                        + ChatOrganization.snippet(message.label(), query.getText().toString()));
                return item;
            }
        };
        list.setAdapter(adapter);
        Runnable refresh = () -> {
            String needle = query.getText().toString().trim();
            boolean onlyStars = starred.isChecked();
            matches.clear();
            if (!needle.isEmpty() || onlyStars) {
                for (int i = chat.messages.size() - 1; i >= 0; i--) {
                    Sessions.Msg m = chat.messages.get(i);
                    if ((m.kind == Bubble.Kind.USER || m.kind == Bubble.Kind.BUDDY)
                            && (!onlyStars || m.starred) && ChatOrganization.matches(needle, m.label())) matches.add(m);
                }
            }
            empty.setText(needle.isEmpty() ? (onlyStars ? R.string.chat_lookup_no_stars
                    : R.string.chat_lookup_prompt) : R.string.sidebar_no_matches);
            adapter.notifyDataSetChanged();
        };
        Runnable debounce = () -> {
            query.removeCallbacks(refresh);
            query.postDelayed(refresh, 100);
        };
        query.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { debounce.run(); }
            @Override public void afterTextChanged(Editable s) {}
        });
        starred.setOnCheckedChangeListener((button, checked) -> {
            query.removeCallbacks(refresh);
            refresh.run();
        });
        query.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            query.removeCallbacks(refresh);
            refresh.run();
            android.view.inputmethod.InputMethodManager keyboard = activity.getSystemService(android.view.inputmethod.InputMethodManager.class);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(query.getWindowToken(), 0);
            return true;
        });
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(R.string.chat_lookup)
                .setView(content).setNegativeButton(android.R.string.cancel, null).create();
        list.setOnItemClickListener((parent, row, index, id) -> {
            if (index >= matches.size()) return;
            Sessions.Msg m = matches.get(index);
            dialog.dismiss();
            onFind.accept(m);
        });
        dialog.setOnDismissListener(d -> query.removeCallbacks(refresh));
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
        query.requestFocus();
        dialog.show();
        refresh.run();
    }
}
