package org.presto.controls;

import android.content.Intent;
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
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONException;
import org.json.JSONObject;
import org.presto.controls.music.Music;

import java.util.ArrayList;
import java.util.List;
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
    private TextView timer, time, whole;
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
    private TextView noteOr(String s, float sp, int color, float weight) {
        TextView t = Look.text(this, note.isEmpty() ? s : undo == null ? note : note + "  ·  Undo", note.isEmpty() ? sp : 16,
                note.isEmpty() ? color : Look.AMBER, note.isEmpty() ? weight : 0);
        Runnable back = undo;
        if (back != null) tap(t, back);
        return t;
    }

    /** Makes the playlist that plays a favorite, or takes it out. */
    private IconButton heart(Music.Playlist p, boolean loved, Runnable tapped) {
        IconButton heart = new IconButton(this, loved ? R.drawable.ic_heart_full : R.drawable.ic_heart,
                (loved ? "Remove from favorites: " : "Add to favorites: ") + p.name(), 27, Look.AMBER, tapped);
        heart.setEnabled(saving == 0);
        heart.setAlpha(saving != 0 ? 0.4f : 1f);
        return heart;
    }

    private View rename() {
        Stack v = page("Rename", this::endRename);
        LinearLayout box = box();
        field = input(newName, "Name", EditorInfo.IME_ACTION_DONE, t -> newName = t);
        field.setFilters(new InputFilter[] {new InputFilter.LengthFilter(MAX_NAME)});
        field.setOnEditorActionListener((t, action, e) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            saveName();
            return true;
        });
        box.addView(field, new LinearLayout.LayoutParams(0, -1, 1));
        v.gap(BOX_GAP).add(box, BOX);
        v.gap(12).add(action("Save", this::saveName).paint(0, Look.AMBER, Look.LIT_TILE, Look.LIT_EDGE), 57);
        ui.post(() -> keyboard(true));
        return scroll(v);
    }

    /** A column under the usual top row. */
    private Stack page(String title, Runnable back) {
        Stack v = new Stack(this, 1, 26);
        header(v, title, back, null);
        return v;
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
            row.setBackground(Look.shape(this, Look.TILE, Look.EDGE, 18));
            TextView handle = NowPlaying.line(this, "≡", 28, Look.GRAY, Gravity.CENTER);
            handle.setContentDescription("Drag to move " + p.name());
            row.addView(handle, new LinearLayout.LayoutParams(dp(68), -1));
            TextView name = Look.text(this, p.name(), 18, Look.WHITE, 0.6f);
            tap(name, () -> {
                if (saving != 0) return;
                renaming = p;
                newName = p.name();
                rebuild();
            });
            row.addView(name, new LinearLayout.LayoutParams(0, -1, 1));
            row.addView(new IconButton(this, R.drawable.ic_close, "Remove " + p.name(), 19, Look.QUIET,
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
        Stack v = new Stack(this, 1, 26);
        v.setGravity(Gravity.CENTER);
        boolean song = uri.startsWith("spotify:track:");
        TextView t = Look.text(this, song ? "Loading " + name.trim() + "…" : "Loading " + name + "playlist…", 21, Look.WHITE, 0.8f);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(false);
        v.add(t, -2);
        v.gap(28).add(action("Cancel", () -> {
            tapped = null;
            lists = true;
            music.stop();
            rebuild();
        }), 57);
        return v;
    }

    private void show(boolean playlists) {
        lists = playlists;
        listView = null; // starts at the top
        rebuild();
    }

    private View playlists() {
        Stack v = page("Music", () -> {
            if (editing) {
                editing = false;
                rebuild();
            } else if (music.on()) {
                show(false);
            } else {
                finish();
            }
        });
        ScrollView s = scroll(v);
        // Exactly where and as big as the search box, so tapping it seems to open it.
        v.gap(BOX_GAP).add(new Pill(this, R.drawable.ic_search, 22, 12, "Search Spotify", 17, 0, 18, 0, () -> {
            searching = true;
            rebuild();
        }).lead(20).paint(Look.GRAY, Look.GRAY, Look.TILE, Look.EDGE), BOX);
        if (music.failed()) {
            TextView error = label(music.problem(), 16, Look.AMBER);
            error.setSingleLine(false);
            v.gap(16).add(error, -2);
        }
        List<Music.Playlist> all = listed;
        if (all.isEmpty()) editing = false;
        LinearLayout head = row();
        TextView title = noteOr("Favorites", 21, Look.WHITE, 0.8f);
        head.addView(title, new LinearLayout.LayoutParams(0, -1, 1));
        if (!all.isEmpty()) {
            TextView edit = small(editing ? "Done" : "Edit", () -> {
                editing = !editing;
                rebuild();
            });
            edit.setPadding(dp(20), 0, 0, 0);
            head.addView(edit, new LinearLayout.LayoutParams(-2, -1));
        }
        v.gap(20).add(head, 48);
        if (all.isEmpty()) v.add(hint("Search for a playlist and tap its heart to save it here."), -2);
        if (editing) {
            v.add(hint("The first three favorites appear on Home."), -2);
            v.gap(12).add(editList(s, all), -2);
        } else {
            v.gap(8);
            tiles(v, all);
        }
        v.wide(new View(this), 24);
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

    private TextView hint(String s) {
        TextView t = label(s, 15, Look.GRAY);
        t.setSingleLine(false);
        return t;
    }

    /** The favorites, as big as on Home. */
    private void tiles(Stack v, List<Music.Playlist> all) {
        float width = roomWidth() - 52;
        int columns = Math.max(3, (int) (width / 130));
        float size = (width - 12 * (columns - 1)) / columns;
        for (int i = 0; i < all.size(); i += columns) {
            LinearLayout row = new LinearLayout(this);
            for (int j = i; j < i + columns; j++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
                if (j > i) lp.leftMargin = dp(12);
                if (j >= all.size()) {
                    row.addView(new View(this), lp);
                    continue;
                }
                Music.Playlist p = all.get(j);
                boolean current = music.on() && p.uri().equals(music.playlist());
                row.addView(NowPlaying.playlist(this, p, size, current ? music.playing() ? "Playing" : "Paused" : "", () -> {
                    if (current) lists = false;
                    else start(p.uri(), p.name(), "");
                    rebuild();
                }), lp);
            }
            if (i > 0) v.gap(20);
            v.add(row, -2);
        }
    }

    /** called: how a search result is named while it loads; "" for a favorite. */
    private void start(String uri, String name, String called) {
        tapped = uri;
        tappedName = called;
        music.play(uri, name);
        ui.removeCallbacks(loadingTooLong);
        ui.postDelayed(loadingTooLong, LOADING_MAX_MS);
    }

    // ---------------------------------------------------------------- search

    private View search() {
        Stack v = page("Search", () -> {
            endSearch();
            rebuild();
        });
        LinearLayout box = box();
        box.addView(Look.icon(this, R.drawable.ic_search, Look.WHITE), new LinearLayout.LayoutParams(dp(22), dp(22)));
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
        box.addView(field, new LinearLayout.LayoutParams(0, -1, 1));
        box.addView(new IconButton(this, R.drawable.ic_close, "Clear", 19, Look.QUIET, () -> {
            field.setText("");
            keyboard(true);
        }));
        v.gap(BOX_GAP).add(box, BOX);

        resultList = column();
        v.gap(16).add(resultList, -2);
        v.wide(new View(this), 24);
        showResults();

        if (query.isEmpty()) ui.post(() -> keyboard(true));
        return scroll(v);
    }

    /** The frame around what is typed. */
    private LinearLayout box() {
        LinearLayout box = new LinearLayout(this);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(20), 0, dp(6), 0);
        box.setBackground(Look.shape(this, Look.TILE, 0xff5a5a60, 18));
        return box;
    }

    private EditText input(String text, String hint, int action, Consumer<String> typed) {
        EditText t = new EditText(this);
        t.setBackground(null);
        t.setTypeface(getResources().getFont(R.font.inter));
        t.setTextSize(17);
        t.setTextColor(Look.WHITE);
        t.setHint(hint);
        t.setHintTextColor(Look.QUIET);
        t.setSingleLine();
        // Nothing typed here is learned or suggested to the next person.
        t.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        t.setImeOptions(action | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        t.setPadding(dp(12), 0, dp(8), 0);
        GradientDrawable cursor = new GradientDrawable();
        cursor.setColor(Look.AMBER);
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
            resultList.addView(NowPlaying.line(this, note, 17, Look.GRAY, Gravity.CENTER), nl);
        }
        if (searchFailed) {
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, dp(57));
            rl.topMargin = dp(16);
            resultList.addView(action("Retry search", this::runSearch), rl);
        }
        if (found == null || found.isEmpty()) return;
        if (!this.note.isEmpty()) resultList.addView(noteOr("", 16, Look.WHITE, 0), new LinearLayout.LayoutParams(-1, dp(48)));
        LinearLayout chips = new LinearLayout(this);
        for (String k : new String[] {ALL, SONGS, PLAYLISTS}) {
            boolean chosen = k.equals(filter);
            Pill c = new Pill(this, 0, 0, 0, k, 15, 0.6f, 21, 3, () -> {
                touched();
                filter = k;
                keyboard(false); // to see the list
                showResults();
            }).paint(0, chosen ? Look.AMBER : 0xffcccccc, chosen ? Look.LIT_TILE : Look.TILE, chosen ? Look.LIT_EDGE : Look.EDGE);
            c.setSelected(chosen);
            c.setPadding(dp(20), 0, dp(20), 0);
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, dp(48));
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
                        17, Look.GRAY, Gravity.CENTER), nl);
            }
            group(null, l, l.size());
        }
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
        sl.topMargin = dp(10);
        resultList.addView(NowPlaying.line(this, "Spotify", 13, Look.GRAY, Gravity.END), sl);
    }

    /** A heading (or none) and up to max rows. Nothing for an empty kind. */
    private void group(String heading, List<Music.Found> l, int max) {
        if (l.isEmpty()) return;
        if (heading != null) {
            LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, -2);
            hl.topMargin = dp(16);
            resultList.addView(NowPlaying.line(this, heading, 16, Look.GRAY, Gravity.START), hl);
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
        cover.setBackgroundColor(Look.TILE);
        Look.round(cover, 10);
        row.addView(cover, new LinearLayout.LayoutParams(dp(56), dp(56)));
        Covers.get(this).image(f.cover(), cover);
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(dp(14), 0, 0, 0);
        words.addView(Look.text(this, f.name(), 17, Look.WHITE, 0.6f));
        if (!f.owner().isEmpty()) words.addView(NowPlaying.line(this,
                (f.song() ? "Artist mix · " : "by ") + f.owner(), 14, Look.GRAY, Gravity.START));
        row.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        tap(row, () -> {
            keyboard(false);
            endSearch();
            lists = false;
            start(f.uri(), f.name(), f.name());
            rebuild();
        });
        if (f.song()) {
            box.addView(row);
        } else {
            LinearLayout both = row();
            both.addView(row, share());
            int index = favorite(f.uri());
            both.addView(heart(new Music.Playlist(f.name(), f.uri()), index >= 0, () -> {
                int now = favorite(f.uri());
                if (now < 0) addFavorite(new Music.Playlist(f.name(), f.uri()), -1, "Added to favorites");
                else removeFavorite(music.playlists().get(now));
            }));
            box.addView(both);
        }
        feedback(box);
        View line = new View(this);
        line.setBackgroundColor(Look.EDGE);
        box.addView(line, new LinearLayout.LayoutParams(-1, dp(1)));
        return box;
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
        ui.removeCallbacks(runSearch);
        ui.removeCallbacks(searchTooLong);
        music.stopSearching();
    }

    private View player() {
        String uri = music.playlist();
        int i = favorite(uri);
        Music.Playlist p = i >= 0 ? music.playlists().get(i) : new Music.Playlist(music.name(), uri);
        boolean list = uri.startsWith("spotify:playlist:");

        LinearLayout right = row();
        right.setPadding(dp(20), 0, dp(26), 0);
        ImageView watch = Look.icon(this, R.drawable.ic_timer, Look.GRAY);
        right.addView(watch, new LinearLayout.LayoutParams(dp(20), dp(20)));
        timer = label("", 17, Look.GRAY);
        timer.setFontFeatureSettings("tnum"); // digits of one width: nothing moves as it counts
        timer.setPadding(dp(9), 0, 0, 0);
        right.addView(timer);
        right.setContentDescription("Sleep timer");
        tap(right, () -> { timerPicker = true; rebuild(); });
        timerIcon = watch;

        FrameLayout about = new FrameLayout(this);
        TextView song = Look.text(this, music.title(), 27, Look.WHITE, BOLD_TITLE);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(-1, dp(line(34)));
        sp.rightMargin = dp(list ? 56 : 0);
        about.addView(song, sp);
        FrameLayout.LayoutParams ap = new FrameLayout.LayoutParams(-1, dp(line(22)), Gravity.BOTTOM);
        ap.setMargins(0, 0, dp(list ? 56 : 0), dp(7));
        about.addView(label(music.artist(), 17, Look.GRAY), ap);
        if (list) {
            FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(-2, -2, Gravity.END);
            hp.setMargins(0, dp(8), dp(-3), 0);
            about.addView(heart(p, i >= 0, () -> {
                if (i >= 0) removeFavorite(p);
                else addFavorite(p, -1, "Added to favorites");
            }), hp);
        }
        // The line below the song: where it comes from, or for a while what just happened.
        View source = !note.isEmpty() ? noteOr("", 16, Look.WHITE, 0)
                : !music.modeError().isEmpty() ? label(music.modeError(), 14, Look.AMBER)
                : NowPlaying.source(this, "Spotify  ·  " + (!list ? "Song and artist mix" : p.name().isEmpty() ? "Playlist" : p.name()), 17, 14);

        progress = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setProgressDrawable(rail());
        progress.setContentDescription("Song progress");
        LinearLayout times = row();
        time = label("", 14, Look.GRAY);
        time.setFontFeatureSettings("tnum"); // digits of one width: nothing moves as it counts
        times.addView(time, share());
        whole = label("", 14, Look.GRAY);
        times.addView(whole);

        FrameLayout play = new FrameLayout(this);
        play.addView(NowPlaying.controls(this, music, false), new FrameLayout.LayoutParams(-1, -1));
        play.addView(mode(R.drawable.ic_shuffle, music.shuffle() ? "Shuffle on" : "Shuffle off", music.shuffle(), music::changeShuffle),
                new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL | Gravity.START));
        play.addView(mode(music.repeat() == 2 ? R.drawable.ic_repeat_one : R.drawable.ic_repeat,
                new String[] {"Repeat off", "Repeat all", "Repeat one"}[music.repeat()], music.repeat() != 0, music::changeRepeat),
                new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL | Gravity.END));
        play.setPadding(dp(15), 0, dp(15), 0);

        LinearLayout actions = new LinearLayout(this);
        actions.addView(new Pill(this, R.drawable.ic_grid, 17, 12, "Playlists", 16, MEDIUM, 18, 0, () -> show(true)),
                new LinearLayout.LayoutParams(0, -1, 1));
        LinearLayout.LayoutParams stop = new LinearLayout.LayoutParams(0, -1, 1);
        stop.leftMargin = dp(12);
        actions.addView(new Pill(this, R.drawable.ic_stop, 18, 10, "Stop", 16, MEDIUM, 18, 0, music::stop), stop);

        View page = landscape() ? wide(right, about, source, times, play, actions) : tall(right, about, source, times, play, actions);
        updateClock();
        return scroll(page);
    }

    private static final float BOLD_TITLE = 1.1f, MEDIUM = Look.MEDIUM;
    private ImageView timerIcon;

    private View tall(View right, View about, View source, View times, View play, View actions) {
        float controls = top() + (holeMiddle() > 0 ? 0 : 48) + line(69) + 38 + 5 + line(18) + 72 + 91 + 57 + 12, gaps = 30 + 30 + 11 + 11 + 25 + 37 + 34;
        float side = Math.max(140, Math.min(300, roomHeight() - controls - gaps * 0.6f)); // the cover gives way before the gaps do
        Stack v = new Stack(this, squeeze(controls + side, gaps), 26);
        header(v, "", this::finish, right);
        FrameLayout art = new FrameLayout(this);
        art.addView(NowPlaying.cover(this, music, 18), new FrameLayout.LayoutParams(dp(side), dp(side), Gravity.CENTER));
        v.gap(30).add(art, side);
        v.gap(30).add(about, line(69));
        v.gap(-5).add(source, 48); // to touch "Undo"
        v.gap(-5).gap(16).add(progress, 5);
        v.gap(11).add(times, line(18));
        v.gap(25).wide(play, 72);
        volumePanel = new VolumePanel(this, 26);
        v.gap(37).wide(volumePanel, -2);
        v.gap(-14).gap(34).add(actions, 57);
        v.wide(new View(this), 12);
        return v;
    }

    /** The song at the left, everything to touch at the right. */
    private View wide(View right, View about, View source, View times, View play, View actions) {
        float half = Math.min(400, (roomWidth() - 40) / 2), side = Math.max(100, Math.min(half, roomHeight() - 56 - line(69) - 48 - 16));
        Stack v = new Stack(this, 1, 0);
        header(v, "", this::finish, right);
        LinearLayout both = new LinearLayout(this);
        both.setGravity(Gravity.CENTER_HORIZONTAL);
        Stack song = new Stack(this, 1, 0);
        FrameLayout art = new FrameLayout(this);
        art.addView(NowPlaying.cover(this, music, 18), new FrameLayout.LayoutParams(dp(side), dp(side), Gravity.START));
        song.add(art, side);
        song.gap(12).add(about, line(69));
        song.gap(-7).add(source, 48);
        both.addView(song, new LinearLayout.LayoutParams(dp(half - 26), -2));
        both.addView(new View(this), new LinearLayout.LayoutParams(dp(40), 1));
        Stack touch = new Stack(this, 1, 0);
        touch.gap(12).add(progress, 5);
        touch.gap(8).add(times, line(18));
        touch.gap(4).add(play, 72);
        volumePanel = new VolumePanel(this, 0);
        touch.gap(8).add(volumePanel, -2);
        touch.gap(4).add(actions, 57);
        both.addView(touch, new LinearLayout.LayoutParams(dp(half - 26), -2));
        v.gap(4).add(both, -2);
        return v;
    }

    private IconButton mode(int icon, String label, boolean on, Runnable change) {
        IconButton b = new IconButton(this, icon, label, 22, on ? Look.AMBER : Look.GRAY, change);
        b.setEnabled(!music.changingMode());
        b.setAlpha(music.changingMode() ? 0.4f : 1);
        return b;
    }

    private android.graphics.drawable.Drawable rail() {
        android.graphics.drawable.LayerDrawable d = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[] {
                Look.shape(this, Look.RAIL, 0, 2.5f), new android.graphics.drawable.ScaleDrawable(
                        Look.shape(this, Look.WHITE, 0, 2.5f), Gravity.START, 1, -1)});
        d.setId(0, android.R.id.background);
        d.setId(1, android.R.id.progress);
        return d;
    }

    private static String timestamp(long ms) {
        return String.format(java.util.Locale.ROOT, "%d:%02d", ms / 60_000, ms / 1000 % 60);
    }

    private void updateClock() {
        long remaining = Math.max(0, music.deadline() - android.os.SystemClock.elapsedRealtime());
        timer.setText(music.endOfSong() ? "End of song" : remaining == 0 ? "Sleep timer" : timestamp(remaining));
        int color = remaining > 0 || music.endOfSong() ? Look.AMBER : Look.GRAY;
        timer.setTextColor(color);
        timerIcon.setColorFilter(color);
        int n = music.position();
        progress.setMax(Math.max(1, music.duration()));
        progress.setProgress(n);
        time.setText(timestamp(n));
        whole.setText(timestamp(music.duration()));
        ui.postDelayed(clock, 1000);
    }

    private void setTimer(int minutes) {
        timerPicker = false;
        music.setTimer(minutes);
        rebuild();
    }

    private View timerOptions() {
        Stack v = page("Sleep timer", () -> { timerPicker = false; rebuild(); });
        v.gap(landscape() ? 16 : 44);
        int[][] choices = {{15, 30}, {60, -1}};
        for (int[] two : choices) {
            LinearLayout row = new LinearLayout(this);
            for (int n : two) {
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1);
                if (row.getChildCount() > 0) p.leftMargin = dp(12);
                row.addView(action(n == -1 ? "End of this song" : n + " minutes", () -> setTimer(n)), p);
            }
            v.add(row, 60).gap(12);
        }
        LinearLayout words = row();
        words.addView(label("Custom duration", 16, Look.GRAY), share());
        TextView value = Look.text(this, customMinutes + " min", 19, Look.AMBER, 0.9f);
        words.addView(value);
        v.gap(24).add(words, line(24));
        Slider minutes = new Slider(this, "Timer in minutes", 11, 27, Look.AMBER).onMove(n -> {
            customMinutes = n;
            value.setText(n + " min");
        }, false);
        minutes.setMin(1);
        minutes.setMax(120);
        minutes.setProgress(customMinutes);
        v.gap(6).add(minutes, 48);
        v.gap(20).add(action("Start", () -> setTimer(customMinutes)).paint(0, Look.AMBER, Look.LIT_TILE, Look.LIT_EDGE), 57);
        if (music.endOfSong() || music.deadline() > 0) v.gap(12).add(action("Cancel timer", () -> setTimer(0)), 57);
        v.wide(new View(this), 24);
        return scroll(v);
    }

    @Override VolumePanel volumePanel() { return volumePanel; }

    /** The search box, and the "Search Spotify" button that stands in for it: height and gap below Back. */
    private static final int BOX = 60, BOX_GAP = 28;

    private TextView small(String s, Runnable r) {
        TextView t = label(s, 17, Look.GRAY);
        tap(t, r);
        return t;
    }
}
