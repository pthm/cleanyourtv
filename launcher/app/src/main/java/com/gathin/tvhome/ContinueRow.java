package com.gathin.tvhome;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Continue watching: a row of poster cards between the clock and the app grid, and behind the page a halo,
 * the focused poster blurred and stretched over the screen (HeroArt). Hidden while there is nothing to show.
 */
final class ContinueRow {
    /** Where Up and Down go from the row; MainActivity knows the top bar and the grid. */
    interface Nav {
        void up();

        void down();
    }

    private static final float HALO_ALPHA = 0.9f;

    private final Activity activity;
    private final View block;
    private final RecyclerView row;
    private final ImageView halo;
    private final Nav nav;
    private final int maxDays;
    private final ContinueWatching.Posters posters;
    private final ExecutorService loader = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Bitmap> haloCache = new HashMap<>();
    private List<ContinueWatching.Item> items = new ArrayList<>();
    private int lastFocused;
    private String haloUrl;

    ContinueRow(Activity activity, View block, RecyclerView row, ImageView halo, int maxDays, Nav nav) {
        this.activity = activity;
        this.block = block;
        this.row = row;
        this.halo = halo;
        this.maxDays = maxDays;
        this.nav = nav;
        posters = new ContinueWatching.Posters(activity);
        row.setLayoutManager(new LinearLayoutManager(activity, RecyclerView.HORIZONTAL, false));
        row.setItemAnimator(null);
        row.setAdapter(new Adapter());
        halo.forceHasOverlappingRendering(false);
    }

    /** Reads the rows again (off the main thread); rebinds only when they changed, keeping focus on the row. */
    void refresh() {
        loader.execute(() -> {
            List<ContinueWatching.Item> fresh = ContinueWatching.load(activity, maxDays);
            main.post(() -> {
                if (activity.isDestroyed() || sameKeys(fresh, items)) return;
                boolean hadFocus = row.hasFocus();
                items = fresh;
                lastFocused = Math.min(lastFocused, Math.max(0, items.size() - 1));
                row.getAdapter().notifyDataSetChanged();
                block.setVisibility(items.isEmpty() ? View.GONE : View.VISIBLE);
                activity.findViewById(R.id.cwScrim).setVisibility(items.isEmpty() ? View.GONE : View.VISIBLE);
                if (items.isEmpty()) {
                    halo.animate().alpha(0f).setDuration(300).start();
                    if (hadFocus) nav.down();
                    return;
                }
                showHalo(items.get(lastFocused));
                if (hadFocus) row.post(this::focus);
            });
        });
    }

    /** Puts focus on the card last focused; false when the row is hidden. */
    boolean focus() {
        if (items.isEmpty() || block.getVisibility() != View.VISIBLE) return false;
        RecyclerView.ViewHolder vh = row.findViewHolderForAdapterPosition(lastFocused);
        if (vh != null) return vh.itemView.findViewById(R.id.cwCard).requestFocus();
        row.scrollToPosition(lastFocused);
        row.post(() -> {
            RecyclerView.ViewHolder later = row.findViewHolderForAdapterPosition(lastFocused);
            if (later != null) later.itemView.findViewById(R.id.cwCard).requestFocus();
        });
        return true;
    }

    void destroy() {
        loader.shutdownNow();
        posters.shutdown();
    }

    private static boolean sameKeys(List<ContinueWatching.Item> a, List<ContinueWatching.Item> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            ContinueWatching.Item x = a.get(i), y = b.get(i);
            if (!x.key().equals(y.key()) || x.progress != y.progress || !String.valueOf(x.poster).equals(String.valueOf(y.poster))) return false;
        }
        return true;
    }

    /** Fade the halo over to this item's poster, once the poster is loaded. */
    private void showHalo(ContinueWatching.Item it) {
        String url = it.poster;
        if (url == null || url.equals(haloUrl)) return;
        haloUrl = url;
        posters.load(url, bmp -> {
            if (bmp == null || !url.equals(haloUrl)) return;
            Bitmap art = haloCache.get(url);
            if (art == null) {
                art = HeroArt.from(new BitmapDrawable(activity.getResources(), bmp));
                if (art == null) return;
                haloCache.put(url, art);
            }
            Bitmap next = art;
            halo.setVisibility(View.VISIBLE);
            halo.animate().cancel();
            if (halo.getAlpha() == 0f) {
                halo.setImageBitmap(next);
                halo.animate().alpha(HALO_ALPHA).setDuration(600).start();
                return;
            }
            halo.animate().alpha(0f).setDuration(160).withEndAction(() -> {
                halo.setImageBitmap(next);
                halo.animate().alpha(HALO_ALPHA).setDuration(480).start();
            }).start();
        });
    }

    private void open(ContinueWatching.Item it) {
        Intent i = ContinueWatching.intent(activity, it);
        if (i == null) return;
        try {
            activity.startActivity(i);
        } catch (ActivityNotFoundException | SecurityException ignored) {
            // the app went away between the query and the click
        }
    }

    private static final class Holder extends RecyclerView.ViewHolder {
        final View card, fill, track;
        final ImageView poster;
        final TextView title, meta, fallback;

        Holder(View v) {
            super(v);
            card = v.findViewById(R.id.cwCard);
            poster = v.findViewById(R.id.cwPoster);
            fallback = v.findViewById(R.id.cwFallback);
            track = v.findViewById(R.id.cwTrack);
            fill = v.findViewById(R.id.cwFill);
            title = v.findViewById(R.id.cwTitle);
            meta = v.findViewById(R.id.cwMeta);
            card.setClipToOutline(true);
        }
    }

    private final class Adapter extends RecyclerView.Adapter<Holder> {
        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            Holder h = new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_continue, parent, false));
            h.card.setOnFocusChangeListener((v, focused) -> {
                float s = focused ? 1.07f : 1f;
                v.animate().scaleX(s).scaleY(s).setDuration(160).start();
                int pos = h.getBindingAdapterPosition();
                if (!focused || pos == RecyclerView.NO_POSITION) return;
                lastFocused = pos;
                showHalo(items.get(pos));
            });
            h.card.setOnClickListener(v -> {
                int pos = h.getBindingAdapterPosition();
                if (pos != RecyclerView.NO_POSITION) open(items.get(pos));
            });
            h.card.setOnKeyListener((v, keyCode, e) -> {
                if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
                int pos = h.getBindingAdapterPosition();
                switch (keyCode) {
                    case KeyEvent.KEYCODE_DPAD_UP:
                        nav.up();
                        return true;
                    case KeyEvent.KEYCODE_DPAD_DOWN:
                        nav.down();
                        return true;
                    case KeyEvent.KEYCODE_DPAD_LEFT:
                        return pos == 0;   // the row's ends: no wrap, no escape
                    case KeyEvent.KEYCODE_DPAD_RIGHT:
                        return pos == items.size() - 1;
                    default:
                        return false;
                }
            });
            return h;
        }

        @Override
        public void onBindViewHolder(@NonNull Holder h, int position) {
            ContinueWatching.Item it = items.get(position);
            h.title.setText(it.title);
            h.meta.setText(it.meta);
            h.card.setContentDescription(it.title);
            h.track.setVisibility(it.progress > 0f ? View.VISIBLE : View.GONE);
            h.fill.setPivotX(0f);
            h.fill.setScaleX(it.progress);
            h.fallback.setText(it.title);
            String url = it.poster;
            h.poster.setTag(url);
            Bitmap hit = posters.cached(url);
            h.poster.setImageBitmap(hit);
            h.fallback.setVisibility(hit == null ? View.VISIBLE : View.GONE);
            if (hit == null && url != null) posters.load(url, bmp -> {
                if (bmp == null || !url.equals(h.poster.getTag())) return;
                h.poster.setImageBitmap(bmp);
                h.fallback.setVisibility(View.GONE);
            });
        }

        @Override
        public int getItemCount() {
            return items.size();
        }
    }
}
