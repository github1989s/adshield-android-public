package com.adshield.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.List;

/** "My Playlists": all your playlists. Tap one to open it, long-press to rename or delete. */
public class PlaylistsActivity extends Activity {

    private List<PlaylistStore.Playlist> lists;
    private BaseAdapter adapter;
    private TextView empty;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_playlists);
        empty = findViewById(R.id.empty);
        ListView list = findViewById(R.id.list);

        adapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return lists == null ? 0 : lists.size();
            }

            @Override
            public Object getItem(int i) {
                return lists.get(i);
            }

            @Override
            public long getItemId(int i) {
                return i;
            }

            @Override
            public View getView(int i, View convert, ViewGroup parent) {
                PlaylistStore.Playlist p = lists.get(i);
                int n = p.videos.size();
                return Rows.make(PlaylistsActivity.this, convert, "📃  " + p.name,
                        getResources().getQuantityString(R.plurals.video_count, n, n));
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((a, v, i, id) ->
                startActivity(new Intent(this, PlaylistActivity.class).putExtra(PlaylistActivity.EXTRA_INDEX, i)));
        list.setOnItemLongClickListener((a, v, i, id) -> {
            showOptions(i);
            return true;
        });
        findViewById(R.id.btn_new).setOnClickListener(v -> askName(this, getString(R.string.pl_new), "", name -> {
            lists.add(new PlaylistStore.Playlist(name));
            PlaylistStore.save(this, lists);
            refresh();
        }));
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        lists = PlaylistStore.load(this);
        empty.setVisibility(lists.isEmpty() ? View.VISIBLE : View.GONE);
        adapter.notifyDataSetChanged();
    }

    private void showOptions(int i) {
        PlaylistStore.Playlist p = lists.get(i);
        new AlertDialog.Builder(this)
                .setTitle(p.name)
                .setItems(new CharSequence[]{getString(R.string.pl_rename), getString(R.string.pl_delete)}, (d, which) -> {
                    if (which == 0) {
                        askName(this, getString(R.string.pl_rename), p.name, name -> {
                            p.name = name;
                            PlaylistStore.save(this, lists);
                            refresh();
                        });
                    } else {
                        new AlertDialog.Builder(this)
                                .setMessage(getString(R.string.pl_delete_confirm, p.name))
                                .setPositiveButton(R.string.pl_delete, (d2, w) -> {
                                    lists.remove(i);
                                    PlaylistStore.save(this, lists);
                                    refresh();
                                })
                                .setNegativeButton(R.string.cancel, null)
                                .show();
                    }
                })
                .show();
    }

    interface NameCallback {
        void onName(String name);
    }

    /** Small "type a name" dialog, shared with the browser and playlist screens. */
    static void askName(Context c, String title, String initial, NameCallback cb) {
        EditText input = new EditText(c);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setText(initial);
        input.setSelection(initial.length());
        input.setHint(R.string.pl_name_hint);
        input.setSingleLine(true);
        FrameLayout box = new FrameLayout(c);
        int pad = (int) (20 * c.getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(input);
        new AlertDialog.Builder(c)
                .setTitle(title)
                .setView(box)
                .setPositiveButton(R.string.ok, (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (!name.isEmpty()) cb.onName(name);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** Builds a simple two-line list row (title + subtitle). */
    static final class Rows {
        static View make(Context c, View convert, String title, String subtitle) {
            LinearLayout row;
            TextView t1;
            TextView t2;
            if (convert instanceof LinearLayout && convert.getTag() instanceof TextView[]) {
                row = (LinearLayout) convert;
                TextView[] tv = (TextView[]) convert.getTag();
                t1 = tv[0];
                t2 = tv[1];
            } else {
                float dp = c.getResources().getDisplayMetrics().density;
                row = new LinearLayout(c);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight((int) (64 * dp));
                row.setPadding((int) (18 * dp), (int) (10 * dp), (int) (18 * dp), (int) (10 * dp));
                t1 = new TextView(c);
                t1.setTextColor(c.getColor(R.color.text));
                t1.setTextSize(16);
                t1.setMaxLines(2);
                t2 = new TextView(c);
                t2.setTextColor(c.getColor(R.color.muted));
                t2.setTextSize(13);
                row.addView(t1);
                row.addView(t2);
                row.setTag(new TextView[]{t1, t2});
            }
            t1.setText(title);
            t2.setText(subtitle);
            t2.setVisibility(subtitle == null || subtitle.isEmpty() ? View.GONE : View.VISIBLE);
            return row;
        }
    }
}
