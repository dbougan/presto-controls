package org.presto.controls;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import org.json.JSONException;
import org.json.JSONObject;
import org.presto.controls.music.Music;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Music: the favorite playlists, or the player while something plays. */
public final class MusicActivity extends KioskActivity {
    private static final long RETURN_AFTER_MS = 2 * 60_000; // untouched: back to the home screen
    private Music music;
    private boolean lists; // show the playlists although something plays
    private String tapped; // the tile just touched, until it plays or fails
    // The service gives up by itself; this is for one that crashed meanwhile.
    private static final long LOADING_MAX_MS = 40_000;
    private final Runnable loadingTooLong = () -> {
        tapped = null;
        rebuild();
    };
    private final Runnable goHome = this::finish;
    private final Runnable changed = this::musicChanged;
    private VolumePanel volumePanel;
    private boolean timerPicker;
    private int customMinutes = 45;
    private final Runnable clock = this::updateClock;
    private TextView timer, time;
    private android.widget.ProgressBar progress;

    // Favorites: kept on the server, changed one step at a time.
    private static final long SAVE_MAX_MS = 10_000, NOTE_MS = 8_000;
    private static final int MAX_NAME = 30;   // letters, as on the server
    private boolean editing;                  // the list with handles to sort and remove
    private Music.Playlist renaming;          // the one whose name is being typed, null for none
    private String newName = "";
    private List<Music.Playlist> listed = List.of(); // the favorites as last shown
    private ScrollView listView;              // while the list is shown
    private int listY;                        // how far down it is
    private SortList sort;                    // while it is being edited
    private int saving, saves;                // the change under way, 0 for none; the last one's number
    private String note = "";                 // how the last change went, shown for a while
    private Runnable undo;                    // takes it back; null if it can't be
    private final ExecutorService saver = Executors.newSingleThreadExecutor();
    private final Runnable noteOver = () -> {
        note = "";
        undo = null;
        favoritesChanged();
    };
    private final Runnable saveTooLong = () -> saved("failed", "", null);

    // Search (play only): nothing is kept once the screen goes away.
    private static final long TYPING_PAUSE_MS = 500, SEARCH_MAX_MS = 10_000;
    private boolean searching;
    private String query = "", tappedName = "";
    private String shown = "";               // what the results are for
    private List<Music.Found> found;          // null: none yet
    private boolean searchFailed, waiting;
    private static final String ALL = "All", SONGS = "Songs", PLAYLISTS = "Playlists";
    private String filter = ALL;             // the filter button that is on
    private EditText field;
    private LinearLayout resultList;
    private final Map<String, Bitmap> coverCache = new HashMap<>();
    private final ExecutorService coverLoader = Executors.newSingleThreadExecutor();
    private final Runnable runSearch = this::runSearch;
    private final Runnable searchTooLong = () -> {
        music.stopSearching();
        waiting = false;
        searchFailed = true;
        showResults();
    };
    @Override
    protected void onCreate(Bundle b) {
        music = Music.get(this);
        lists = getIntent().getBooleanExtra("browse", false);
        searching = getIntent().getBooleanExtra("search", false);
        super.onCreate(b);
    }

    /** Opened again: the player first. */
    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        lists = i.getBooleanExtra("browse", false);
        editing = false;
        renaming = null;
        timerPicker = false;
        endSearch();
        searching = i.getBooleanExtra("search", false);
        rebuild();
    }

    @Override
    protected void onStart() {
        super.onStart();
        music.listen(changed);
        rebuild();
    }

    @Override
    protected void onStop() {
        music.unlisten(changed);
        music.stopCovers();
        favoriteCovers.clear();
        ui.removeCallbacks(clock);
        timerPicker = false;
        ui.removeCallbacks(goHome);
        ui.removeCallbacks(loadingTooLong);
        ui.removeCallbacks(noteOver);
        ui.removeCallbacks(saveTooLong);
        saving = 0; // still goes through; only nobody is told
        note = "";
        undo = null;
        editing = false;
        renaming = null;
        tapped = null;
        endSearch(); // the next person starts with an empty box
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        coverLoader.shutdownNow();
        saver.shutdown();
        super.onDestroy();
    }

    private void musicChanged() {
        if (typing() || timerPicker && music.on()) return; // a rebuild would take the box and keyboard away mid-word
        if (music.on() && music.playlist().equals(tapped)) {
            tapped = null;
            lists = false;
        }
        if (music.failed()) tapped = null;
        if (sort != null && sort.dragging()) return; // not under the finger; the drop builds it again
        rebuild();
    }

    /** Changed here, or on the server's page. */
    @Override
    void settingsChanged() {
        if (!listed.equals(music.playlists())) favoritesChanged();
    }

    private boolean typing() { return searching || renaming != null; }

    private void favoritesChanged() {
        if (searching) {
            showResults();
        } else if (!typing() && (sort == null || !sort.dragging())) rebuild();
    }

    // ---------------------------------------------------------------- favorites

    /** Where a playlist is in the favorites, -1 for nowhere. */
    private int favorite(String uri) {
        List<Music.Playlist> l = music.playlists();
        for (int i = 0; i < l.size(); i++) if (l.get(i).uri().equals(uri)) return i;
        return -1;
    }

    /** place: from 0, or -1 for the end. */
    private void addFavorite(Music.Playlist p, int place, String then) { save("add", p, place, then, null); }

    private void removeFavorite(Music.Playlist p) {
        int place = favorite(p.uri());
        save("remove", p, -1, "Removed", () -> addFavorite(p, place, "Back in the favorites"));
    }

    private void save(String what, Music.Playlist p, int place, String then, Runnable back) {
        if (saving != 0) return;
        JSONObject c = new JSONObject();
        try {
            c.put("do", what).put("uri", p.uri());
            if (what.equals("add") || what.equals("rename")) c.put("name", p.name());
            if (place >= 0) c.put("place", place);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        int n = saving = ++saves;
        ui.removeCallbacks(noteOver);
        note = "";
        undo = null;
        ui.postDelayed(saveTooLong, SAVE_MAX_MS);
        SystemLink link = SystemLink.get(this);
        saver.execute(() -> {
            String problem = link.favorites(c);
            ui.post(() -> { if (saving == n) saved(problem, then, back); });
        });
        if (!editing) favoritesChanged(); // the heart goes faint; a dropped row stays where it is until the answer
    }

    private void saved(String problem, String then, Runnable back) {
        saving = 0;
        ui.removeCallbacks(saveTooLong);
        note = problem.isEmpty() ? then : problem.equals("full") ? "The list is full" : "Couldn't save";
        undo = problem.isEmpty() ? back : null;
        if (!note.isEmpty()) ui.postDelayed(noteOver, NOTE_MS);
        favoritesChanged();
    }

    /** How the last change went, with "Undo" if there is a way back; else the text given. */
    private TextView noteOr(String s, int sp, int color, int gravity) {
        TextView t = NowPlaying.line(this, note.isEmpty() ? s : undo == null ? note : note + "   ↶ Undo", sp,
                note.isEmpty() ? color : TEXT, gravity);
        t.setMinHeight(dp(48));
        Runnable back = undo;
        if (back != null) tap(t, back);
        return t;
    }

    /** The playlist that plays, and the heart that makes it a favorite. */
    private View heartRow() {
        String uri = music.playlist();
        int i = favorite(uri);
        Music.Playlist p = i >= 0 ? music.playlists().get(i) : new Music.Playlist(music.name(), uri);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        TextView name = noteOr(p.name().isEmpty() ? "This playlist" : p.name(), 17, NowPlaying.FAINT, Gravity.CENTER);
        name.setMaxWidth(dp(260));
        row.addView(name, new LinearLayout.LayoutParams(-2, dp(48)));
        IconButton heart = new IconButton(this, IconButton.Icon.HEART,
                (i >= 0 ? "Remove from favorites: " : "Add to favorites: ") + p.name(), dp(27), TEXT, () -> {
                    if (i >= 0) removeFavorite(p);
                    else addFavorite(p, -1, "Added to favorites");
                });
        heart.setColor(TEXT, i >= 0);
        heart.setAlpha(saving != 0 ? 0.4f : 1f);
        row.addView(heart);
        return row;
    }

    private View rename() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(28), dp(48), dp(28), dp(28)); // Back and the box where the search has them
        TextView back = small("‹  Back", this::endRename);
        back.setGravity(Gravity.CENTER_VERTICAL);
        v.addView(back);
        LinearLayout box = box();
        field = input(newName, "Name", EditorInfo.IME_ACTION_DONE, t -> newName = t);
        field.setFilters(new InputFilter[] {new InputFilter.LengthFilter(MAX_NAME)});
        field.setOnEditorActionListener((t, action, e) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            saveName();
            return true;
        });
        box.addView(field, new LinearLayout.LayoutParams(0, dp(BOX), 1));
        v.addView(box, boxPlace());
        TextView ok = small("Save", this::saveName);
        ok.setBackground(frame(0xff404040));
        LinearLayout.LayoutParams ol = new LinearLayout.LayoutParams(-1, dp(56));
        ol.topMargin = dp(16);
        v.addView(ok, ol);
        ui.post(() -> keyboard(true));
        ScrollView s = new ScrollView(this);
        s.addView(v);
        return s;
    }

    /** An empty name isn't taken: the box stays. */
    private void saveName() {
        String name = newName.trim();
        if (name.isEmpty() || saving != 0) return;
        Music.Playlist old = renaming;
        endRename();
        if (name.equals(old.name())) return;
        save("rename", new Music.Playlist(name, old.uri()), -1, "Renamed", () -> save("rename", old, -1, "Old name is back", null));
    }

    private void endRename() {
        keyboard(false);
        renaming = null;
        rebuild();
    }

    /** The favorites with a handle to sort them and an X to remove them; a tap on a name changes it. */
    private View editList(ScrollView s, List<Music.Playlist> all) {
        sort = new SortList(this, s, dp(72), dp(10), (from, to) -> save("move", all.get(from), to, "", null));
        for (Music.Playlist p : all) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(frame(0xff404040));
            TextView handle = NowPlaying.line(this, "≡", 30, TEXT, Gravity.CENTER);
            handle.setContentDescription("Drag to move " + p.name());
            row.addView(handle, new LinearLayout.LayoutParams(dp(68), -1));
            TextView name = NowPlaying.line(this, p.name(), 21, TEXT, Gravity.CENTER_VERTICAL);
            tap(name, () -> {
                if (saving != 0) return;
                renaming = p;
                newName = p.name();
                rebuild();
            });
            row.addView(name, new LinearLayout.LayoutParams(0, -1, 1));
            row.addView(new IconButton(this, IconButton.Icon.CLOSE, "Remove " + p.name(), dp(26), NowPlaying.FAINT,
                    () -> removeFavorite(p)), new LinearLayout.LayoutParams(-2, -2));
            sort.add(row, handle);
        }
        return sort;
    }

    @Override
    void touched() {
        super.touched();
        ui.removeCallbacks(goHome);
        ui.postDelayed(goHome, RETURN_AFTER_MS);
    }

    @Override
    View content() {
        ui.removeCallbacks(clock);
        volumePanel = null;
        if (!music.on()) timerPicker = false;
        if (timerPicker) return timerOptions();
        if (listView == null) listY = 0; // another screen was shown: start at the top
        listView = null;
        sort = null;
        listed = music.playlists();
        field = null;
        resultList = null;
        if (renaming != null) return rename(); // the list stays as far down as it is
        if (searching) return search();
        String loading = tapped != null ? tapped : music.starting() ? music.playlist() : null;
        if (loading != null) return loading(loading);
        return music.on() && !lists ? player() : playlists();
    }

    private View loading(String uri) {
        String name = "";
        for (Music.Playlist p : music.playlists()) if (p.uri().equals(uri)) name = p.name() + " ";
        if (name.isEmpty() && !tappedName.isEmpty()) name = "“" + tappedName + "” ";
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(28), dp(24), dp(28), dp(24));
        boolean song = uri.startsWith("spotify:track:");
        TextView t = NowPlaying.line(this, song ? "Loading " + name.trim() + "…" : "Loading " + name + "playlist…",
                24, TEXT, Gravity.CENTER);
        t.setSingleLine(false);
        v.addView(t);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(28);
        v.addView(small("Cancel", () -> {
            tapped = null;
            lists = true;
            music.stop();
            rebuild();
        }), lp);
        return v;
    }

    private void show(boolean playlists) {
        lists = playlists;
        listView = null; // starts at the top
        rebuild();
    }

    private View playlists() {
        ScrollView s = new ScrollView(this);

        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(28), dp(48), dp(28), dp(48));
        TextView back = small("‹  Back", () -> {
            if (editing) {
                editing = false;
                rebuild();
            } else if (music.on()) {
                show(false);
            } else {
                finish();
            }
        });
        back.setGravity(Gravity.CENTER_VERTICAL);
        v.addView(back);
        LinearLayout find = new LinearLayout(this); // the glass right beside the words
        find.setGravity(Gravity.CENTER);
        find.setContentDescription("Search Spotify");
        ImageView glass = new ImageView(this);
        glass.setImageDrawable(new Glass(0xff808080));
        find.addView(glass, new LinearLayout.LayoutParams(dp(26), dp(26)));
        TextView words = NowPlaying.line(this, "Search Spotify", 20, 0xff808080, Gravity.CENTER);
        words.setPadding(dp(12), 0, 0, 0);
        find.addView(words);
        GradientDrawable dashed = frame(0xff404040);
        dashed.setStroke(dp(1), 0xff505050, dp(5), dp(4));
        find.setBackground(dashed);
        tap(find, () -> {
            searching = true;
            rebuild();
        });
        // Exactly where and as big as the search box, so tapping it seems to open it.
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(-1, dp(BOX));
        fl.topMargin = dp(BOX_GAP);
        v.addView(find, fl);
        if (music.failed()) {
            TextView error = label(music.problem(), 16, GOLD);
            error.setSingleLine(false);
            v.addView(error);
        }
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, -2);
        hl.topMargin = dp(16); // as the Lights screen's "Presets"
        List<Music.Playlist> all = listed;
        if (all.isEmpty()) editing = false;
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = noteOr("Favorites", 18, TEXT, Gravity.CENTER_VERTICAL);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        if (!all.isEmpty()) {
            TextView edit = small(editing ? "Done" : "Edit", () -> {
                editing = !editing;
                rebuild();
            });
            edit.setPadding(dp(20), 0, dp(4), 0);
            head.addView(edit);
        }
        v.addView(head, hl);
        if (all.isEmpty()) {
            TextView none = NowPlaying.line(this, "Search for a playlist and tap its heart to save it here.", 17,
                    NowPlaying.FAINT, Gravity.START);
            none.setSingleLine(false);
            v.addView(none);
        }
        if (editing) {
            TextView hint = label("The first three favorites appear on Home.", 15, NowPlaying.FAINT);
            hint.setSingleLine(false);
            v.addView(hint);
            v.addView(editList(s, all));
        } else tiles(v, all);
        s.addView(v);
        listView = s;
        s.setOnScrollChangeListener((x, l, t, ol, ot) -> listY = t);
        if (listY > 0) {
            s.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                @Override
                public void onLayoutChange(View x, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                    s.removeOnLayoutChangeListener(this);
                    s.scrollTo(0, listY);
                }
            });
        }
        return s;
    }

    private final Map<String, String> favoriteCovers = new HashMap<>();

    private void tiles(LinearLayout v, List<Music.Playlist> all) {
        int columns = landscape() ? 3 : 2;
        for (int i = 0; i < all.size(); i += columns) {
            LinearLayout row = row();
            v.addView(row);
            for (int j = 0; j < columns; j++) {
                LinearLayout.LayoutParams lp = share();
                lp.setMargins(dp(5), dp(5), dp(5), dp(5));
                if (i + j >= all.size()) {
                    row.addView(new View(this), lp);
                    continue;
                }
                Music.Playlist p = all.get(i + j);
                boolean current = music.on() && p.uri().equals(music.playlist());
                LinearLayout item = column();
                item.setGravity(Gravity.CENTER);
                item.setPadding(dp(6), dp(12), dp(6), dp(10));
                item.setBackground(tile(current));
                item.setContentDescription((current ? "Open player for " : "Play ") + p.name());
                // ScrollView lays out every favorite. Only fetch artwork once it is drawn.
                ImageView image = new ImageView(this) {
                    boolean requested;
                    @Override protected void onDraw(Canvas canvas) {
                        super.onDraw(canvas);
                        if (requested) return;
                        requested = true;
                        post(() -> {
                            if (!isAttachedToWindow()) return;
                            String known = favoriteCovers.get(p.uri());
                            if (known != null) loadCover(known, this);
                            else music.cover(p.uri(), url -> {
                                favoriteCovers.put(p.uri(), url);
                                if (isAttachedToWindow()) loadCover(url, this);
                            });
                        });
                    }
                };
                image.setImageResource(android.R.drawable.ic_media_play);
                image.setBackgroundColor(0xff19191b);
                image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                item.addView(image, new LinearLayout.LayoutParams(dp(80), dp(80)));
                TextView title = NowPlaying.line(this, p.name(), 17, TEXT, Gravity.CENTER);
                title.setSingleLine(false);
                title.setMaxLines(2);
                item.addView(title, new LinearLayout.LayoutParams(-1, dp(54)));
                item.addView(NowPlaying.line(this, current ? music.playing() ? "Playing" : "Paused" : "▶  Spotify",
                        14, current ? GOLD : NowPlaying.FAINT, Gravity.CENTER));
                tap(item, () -> {
                    if (current) lists = false;
                    else {
                        tapped = p.uri();
                        tappedName = "";
                        music.play(p.uri(), p.name());
                        ui.removeCallbacks(loadingTooLong);
                        ui.postDelayed(loadingTooLong, LOADING_MAX_MS);
                    }
                    rebuild();
                });
                row.addView(item, lp);
            }
        }
    }

    // ---------------------------------------------------------------- search

    private View search() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(28), dp(48), dp(28), dp(28)); // Back where the playlists screen has it
        TextView back = small("‹  Back", () -> {
            endSearch();
            rebuild();
        });
        back.setGravity(Gravity.CENTER_VERTICAL);
        v.addView(back);

        LinearLayout box = box();
        ImageView glass = new ImageView(this);
        glass.setImageDrawable(new Glass(TEXT));
        box.addView(glass, new LinearLayout.LayoutParams(dp(26), dp(26)));
        field = input(query, "Song, artist, playlist, mood…", EditorInfo.IME_ACTION_SEARCH, t -> {
            query = t;
            ui.removeCallbacks(runSearch);
            ui.postDelayed(runSearch, TYPING_PAUSE_MS);
        });
        field.setOnEditorActionListener((t, action, e) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            ui.removeCallbacks(runSearch);
            runSearch();
            keyboard(false); // to see all the results
            return true;
        });
        box.addView(field, new LinearLayout.LayoutParams(0, dp(BOX), 1));
        TextView clear = NowPlaying.line(this, "✕", 20, 0xff707070, Gravity.CENTER);
        clear.setContentDescription("Clear");
        tap(clear, () -> {
            field.setText("");
            keyboard(true);
        });
        box.addView(clear, new LinearLayout.LayoutParams(dp(52), dp(BOX)));
        v.addView(box, boxPlace());

        resultList = new LinearLayout(this);
        resultList.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
        rl.topMargin = dp(16);
        v.addView(resultList, rl);
        showResults();

        if (query.isEmpty()) ui.post(() -> keyboard(true));
        ScrollView sv = new ScrollView(this);
        sv.addView(v);
        return sv;
    }

    /** The frame around what is typed. */
    private LinearLayout box() {
        LinearLayout box = new LinearLayout(this);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(16), 0, dp(4), 0);
        GradientDrawable bg = frame(0xff707070);
        bg.setStroke(dp(2), 0xff707070);
        box.setBackground(bg);
        return box;
    }

    private LinearLayout.LayoutParams boxPlace() {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, dp(BOX));
        l.topMargin = dp(BOX_GAP);
        return l;
    }

    private EditText input(String text, String hint, int action, Consumer<String> typed) {
        EditText t = new EditText(this);
        t.setBackground(null);
        t.setTextSize(20);
        t.setTextColor(0xffc0c0c0);
        t.setHint(hint);
        t.setHintTextColor(0xff505050);
        t.setSingleLine();
        // Nothing typed here is learned or suggested to the next person.
        t.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        t.setImeOptions(action | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        t.setPadding(dp(12), 0, dp(8), 0);
        GradientDrawable cursor = new GradientDrawable();
        cursor.setColor(0xffc0c0c0);
        cursor.setSize(dp(2), dp(24));
        t.setTextCursorDrawable(cursor);
        t.setText(text);
        t.setSelection(text.length());
        t.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int a, int b, int n) {}
            @Override public void onTextChanged(CharSequence c, int a, int b, int n) {}

            @Override
            public void afterTextChanged(Editable e) {
                touched(); // typing counts as being here
                typed.accept(e.toString());
            }
        });
        return t;
    }

    private void runSearch() {
        String q = query.trim();
        if (q.equals(shown) && (found != null || waiting)) return;
        ui.removeCallbacks(searchTooLong);
        music.stopSearching();
        shown = q;
        found = null;
        searchFailed = false;
        waiting = q.length() >= 2;
        if (waiting) {
            if (music.search(q, l -> {
                if (!searching || !q.equals(shown)) return;
                ui.removeCallbacks(searchTooLong);
                waiting = false;
                found = l;
                searchFailed = l == null;
                coverCache.keySet().retainAll(l == null ? List.of() : l.stream().map(Music.Found::cover).toList());
                showResults();
            })) {
                ui.postDelayed(searchTooLong, SEARCH_MAX_MS);
            } else {
                waiting = false;
                searchFailed = true;
            }
        }
        showResults();
    }

    /** Under "All" each kind shows this many; one kind alone shows all Spotify sent (10). */
    private static final int GROUP = 4;

    private void showResults() {
        if (resultList == null) return;
        resultList.removeAllViews();
        String note = searchFailed ? "Search unavailable"
                : waiting && found == null ? "Searching…"
                : found != null && found.isEmpty() ? "Nothing found" : null;
        if (note != null) {
            LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-1, -2);
            nl.topMargin = dp(24);
            resultList.addView(NowPlaying.line(this, note, 18, NowPlaying.FAINT, Gravity.CENTER), nl);
        }
        if (searchFailed) resultList.addView(action("Retry search", this::runSearch));
        if (found == null || found.isEmpty()) return;
        if (!this.note.isEmpty()) resultList.addView(noteOr("", 16, TEXT, Gravity.CENTER_VERTICAL));
        LinearLayout chips = new LinearLayout(this);
        for (String k : new String[] {ALL, SONGS, PLAYLISTS}) {
            TextView c = NowPlaying.line(this, k, 17, k.equals(filter) ? 0xffd0d0d0 : 0xff8a8a8a, Gravity.CENTER);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(22));
            g.setColor(k.equals(filter) ? 0xff2e2e2e : Color.BLACK);
            g.setStroke(dp(1), k.equals(filter) ? 0xff707070 : 0xff404040);
            c.setBackground(g);
            c.setPadding(dp(20), 0, dp(20), 0);
            tap(c, () -> {
                touched();
                filter = k;
                keyboard(false); // to see the list
                showResults();
            });
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, dp(44));
            cl.rightMargin = dp(10);
            chips.addView(c, cl);
        }
        resultList.addView(chips, new LinearLayout.LayoutParams(-1, -2));
        List<Music.Found> songs = new ArrayList<>(), playlists = new ArrayList<>();
        for (Music.Found f : found) (f.song() ? songs : playlists).add(f);
        if (filter.equals(ALL)) {
            group("Songs", songs, GROUP);
            group("Playlists", playlists, GROUP);
        } else {
            List<Music.Found> l = filter.equals(SONGS) ? songs : playlists;
            if (l.isEmpty()) {
                LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-1, -2);
                nl.topMargin = dp(24);
                resultList.addView(NowPlaying.line(this, filter.equals(SONGS) ? "No songs found" : "No playlists found",
                        18, NowPlaying.FAINT, Gravity.CENTER), nl);
            }
            group(null, l, l.size());
        }
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
        sl.topMargin = dp(10);
        resultList.addView(NowPlaying.line(this, "Spotify", 12, 0xff606060, Gravity.END), sl);
    }

    /** A heading (or none) and up to max rows. Nothing for an empty kind. */
    private void group(String heading, List<Music.Found> l, int max) {
        if (l.isEmpty()) return;
        if (heading != null) {
            LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, -2);
            hl.topMargin = dp(16);
            resultList.addView(NowPlaying.line(this, heading, 15, 0xff7a7a7a, Gravity.START), hl);
        } else {
            resultList.addView(new View(this), new LinearLayout.LayoutParams(-1, dp(6)));
        }
        for (int i = 0; i < l.size() && i < max; i++) resultList.addView(resultRow(l.get(i)));
    }

    private View resultRow(Music.Found f) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(76));
        row.setContentDescription("Play " + f.name());
        ImageView cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setAlpha(0.75f); // as dim as the rest
        cover.setBackgroundColor(0xff1c1c1c);
        row.addView(cover, new LinearLayout.LayoutParams(dp(56), dp(56)));
        loadCover(f.cover(), cover);
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(dp(14), 0, 0, 0);
        words.addView(NowPlaying.line(this, f.name(), 19, TEXT, Gravity.START));
        if (!f.owner().isEmpty()) words.addView(NowPlaying.line(this,
                (f.song() ? "Artist mix · " : "by ") + f.owner(), 14, NowPlaying.FAINT, Gravity.START));
        row.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        tap(row, () -> {
            keyboard(false);
            endSearch();
            lists = false;
            tapped = f.uri();
            tappedName = f.name();
            music.play(f.uri(), f.name());
            ui.removeCallbacks(loadingTooLong);
            ui.postDelayed(loadingTooLong, LOADING_MAX_MS);
            rebuild();
        });
        if (f.song()) {
            box.addView(row);
        } else {
            LinearLayout both = row();
            both.addView(row, share());
            int index = favorite(f.uri());
            IconButton heart = new IconButton(this, IconButton.Icon.HEART,
                    (index < 0 ? "Add to favorites: " : "Remove from favorites: ") + f.name(), dp(28), TEXT, () -> {
                        int now = favorite(f.uri());
                        if (now < 0) addFavorite(new Music.Playlist(f.name(), f.uri()), -1, "Added to favorites");
                        else removeFavorite(music.playlists().get(now));
                    });
            heart.setColor(index < 0 ? TEXT : GOLD, index >= 0);
            heart.setEnabled(saving == 0);
            heart.setAlpha(saving == 0 ? 1f : 0.45f);
            both.addView(heart);
            box.addView(both);
        }
        feedback(box);
        View line = new View(this);
        line.setBackgroundColor(0xff1c1c1c);
        box.addView(line, new LinearLayout.LayoutParams(-1, dp(1)));
        return box;
    }

    private void loadCover(String url, ImageView into) {
        if (!url.startsWith("https://")) return;
        Bitmap have = coverCache.get(url);
        if (have != null) {
            into.setImageBitmap(have);
            return;
        }
        into.setTag(url);
        coverLoader.execute(() -> {
            try {
                HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
                h.setConnectTimeout(10_000);
                h.setReadTimeout(10_000);
                Bitmap b;
                try (InputStream in = h.getInputStream()) {
                    b = BitmapFactory.decodeStream(new java.io.BufferedInputStream(in, 1 << 16));
                } finally {
                    h.disconnect();
                }
                if (b == null) return;
                ui.post(() -> {
                    if (!into.isAttachedToWindow()) return;
                    coverCache.put(url, b);
                    if (url.equals(into.getTag())) into.setImageBitmap(b);
                });
            } catch (Exception e) {
                // No cover: the gray square stays.
            }
        });
    }

    private void keyboard(boolean show) {
        if (field == null) return;
        InputMethodManager im = getSystemService(InputMethodManager.class);
        if (show) {
            field.requestFocus();
            im.showSoftInput(field, 0);
        } else {
            field.clearFocus();
            im.hideSoftInputFromWindow(field.getWindowToken(), 0);
        }
    }

    /** Forgets the search: words, results, covers. */
    private void endSearch() {
        if (field != null) keyboard(false);
        searching = false;
        query = shown = "";
        filter = ALL;
        found = null;
        searchFailed = waiting = false;
        coverCache.clear();
        ui.removeCallbacks(runSearch);
        ui.removeCallbacks(searchTooLong);
        music.stopSearching();
    }

    /** A magnifying glass, drawn like the other icons. */
    private final class Glass extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Glass(int color) {
            p.setColor(color);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(2));
            p.setStrokeCap(Paint.Cap.ROUND);
            setBounds(0, 0, dp(26), dp(26));
        }

        @Override
        public void draw(Canvas c) {
            float u = getBounds().width() / 26f;
            c.save();
            c.translate(getBounds().left, getBounds().top);
            c.drawCircle(11 * u, 11 * u, 7.5f * u, p);
            c.drawLine(16.5f * u, 16.5f * u, 23 * u, 23 * u, p);
            c.restore();
        }

        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(android.graphics.ColorFilter f) {}
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    private View player() {
        boolean land = landscape();
        int w = getResources().getDisplayMetrics().widthPixels;
        int h = getResources().getDisplayMetrics().heightPixels - bannerSpace();
        LinearLayout page = column();
        page.setPadding(dp(24), dp(land ? 6 : 48), dp(24), dp(12));
        LinearLayout top = row();
        top.addView(small("‹  Back", this::finish));
        timer = small("", () -> { timerPicker = true; rebuild(); });
        timer.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        top.addView(timer, share());
        page.addView(top);
        LinearLayout body = land ? row() : column();
        body.setGravity(Gravity.CENTER);
        int side = land ? Math.min(h - dp(100), w / 3) : Math.min(w - dp(90), h - dp(585));
        side = Math.max(dp(100), side);
        body.addView(NowPlaying.cover(this, music), new LinearLayout.LayoutParams(side, side));
        LinearLayout d = column();
        d.setPadding(land ? dp(24) : 0, land ? 0 : dp(14), 0, 0);
        d.addView(NowPlaying.line(this, music.title(), 23, TEXT, Gravity.CENTER));
        d.addView(NowPlaying.line(this, music.artist() + "  ·  Spotify", 16, NowPlaying.FAINT, Gravity.CENTER));
        if (music.playlist().startsWith("spotify:playlist:")) d.addView(heartRow(), new LinearLayout.LayoutParams(-1, dp(48)));
        else d.addView(NowPlaying.line(this, "Song and artist mix", 15, NowPlaying.FAINT, Gravity.CENTER));
        LinearLayout elapsed = row();
        progress = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setProgressTintList(ColorStateList.valueOf(GOLD));
        progress.setContentDescription("Song progress");
        elapsed.addView(progress, share());
        time = label("", 14, NowPlaying.FAINT);
        time.setPadding(dp(12), 0, 0, 0);
        elapsed.addView(time);
        d.addView(elapsed, new LinearLayout.LayoutParams(-1, dp(32)));
        d.addView(NowPlaying.controls(this, music, land ? 32 : 40));
        LinearLayout modes = row();
        TextView shuffle = action(music.shuffle() ? "Shuffle on" : "Shuffle off", music::changeShuffle);
        TextView repeat = action(new String[]{"Repeat off", "Repeat all", "Repeat one"}[music.repeat()], music::changeRepeat);
        shuffle.setTextColor(music.shuffle() ? GOLD : TEXT);
        repeat.setTextColor(music.repeat() != 0 ? GOLD : TEXT);
        shuffle.setEnabled(!music.changingMode());
        repeat.setEnabled(!music.changingMode());
        modes.addView(shuffle, share());
        modes.addView(repeat, share());
        d.addView(modes);
        if (!music.modeError().isEmpty()) {
            TextView problem = label(music.modeError(), 15, GOLD);
            problem.setSingleLine(false);
            d.addView(problem);
        }
        volumePanel = new VolumePanel(this);
        d.addView(volumePanel);
        LinearLayout actions = row();
        actions.addView(action("Playlists", () -> show(true)), share());
        actions.addView(action("Stop", music::stop), share());
        d.addView(actions);
        body.addView(d, land ? share() : new LinearLayout.LayoutParams(-1, -2));
        page.addView(body, new LinearLayout.LayoutParams(-1, -2, 1));
        updateClock();
        return scroll(page);
    }

    private static String timestamp(long ms) {
        return String.format(java.util.Locale.ROOT, "%d:%02d", ms / 60_000, ms / 1000 % 60);
    }

    private void updateClock() {
        long remaining = Math.max(0, music.deadline() - android.os.SystemClock.elapsedRealtime());
        timer.setText(music.endOfSong() ? "Timer · End of song" :
                remaining == 0 ? "Sleep timer" : "Timer · " + timestamp(remaining));
        timer.setTextColor(remaining > 0 || music.endOfSong() ? GOLD : TEXT);
        int n = music.position();
        progress.setMax(Math.max(1, music.duration()));
        progress.setProgress(n);
        time.setText(timestamp(n) + " / " + timestamp(music.duration()));
        ui.postDelayed(clock, 1000);
    }

    private void setTimer(int minutes) {
        timerPicker = false;
        music.setTimer(minutes);
        rebuild();
    }

    private View timerOptions() {
        LinearLayout v = column();
        v.setPadding(dp(28), dp(48), dp(28), dp(20));
        TextView back = small("‹  Back", () -> { timerPicker = false; rebuild(); });
        back.setGravity(Gravity.CENTER_VERTICAL);
        v.addView(back);
        v.addView(label("Sleep timer", 24, TEXT));
        for (int n : new int[]{15, 30, 60, -1}) {
            v.addView(action(n == -1 ? "End of this song" : n + " minutes", () -> setTimer(n)));
        }
        TextView start = action("Start · " + customMinutes + " min", () -> setTimer(customMinutes));
        start.setBackground(tile(true));
        v.addView(label("Custom duration", 16, NowPlaying.FAINT));
        SeekBar minutes = new SeekBar(this);
        minutes.setContentDescription("Timer in minutes");
        minutes.setMin(1);
        minutes.setMax(120);
        minutes.setProgress(customMinutes);
        minutes.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar b, int n, boolean user) {
                customMinutes = n;
                start.setText("Start · " + n + " min");
            }
            public void onStartTrackingTouch(SeekBar b) {}
            public void onStopTrackingTouch(SeekBar b) {}
        });
        v.addView(minutes, new LinearLayout.LayoutParams(-1, dp(56)));
        v.addView(start);
        if (music.endOfSong() || music.deadline() > 0) v.addView(action("Cancel timer", () -> setTimer(0)));
        return scroll(v);
    }

    @Override protected void volumeChanged() {
        if (volumePanel != null) volumePanel.update();
    }

    /** The search box, and the "Search Spotify" button that stands in for it: height and gap below Back. */
    private static final int BOX = 60, BOX_GAP = 16;

    private TextView small(String s, Runnable r) {
        TextView t = NowPlaying.line(this, s, 18, TEXT, Gravity.CENTER);
        t.setMinHeight(dp(56));
        tap(t, r);
        return t;
    }

    private GradientDrawable frame(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.BLACK);
        g.setStroke(dp(1), color);
        g.setCornerRadius(dp(16));
        return g;
    }
}
