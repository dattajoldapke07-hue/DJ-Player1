package com.datta.djplayer;

import android.Manifest;
import android.app.Activity;
import android.content.ContentUris;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;

public class MainActivity extends Activity {
    private WebView web;
    private MediaPlayer player;
    private boolean ready, wantPlay;

    private String permission() {
        return Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_AUDIO
                : Manifest.permission.READ_EXTERNAL_STORAGE;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.addJavascriptInterface(new Bridge(), "Android");
        setContentView(web);
        web.loadUrl("file:///android_asset/index.html");
    }

    private void js(String code) { web.post(() -> web.evaluateJavascript(code, null)); }

    @Override public void onRequestPermissionsResult(int r, String[] p, int[] g) {
        js(g.length > 0 && g[0] == PackageManager.PERMISSION_GRANTED ? "onLibrary()" : "onDenied()");
    }

    private static Uri songUri(String id) {
        return ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, Long.parseLong(id));
    }

    private JSONObject song(String id, String title, String path) throws Exception {
        File parent = path == null ? null : new File(path).getParentFile();
        return new JSONObject().put("url", id).put("name", title)
                .put("folder", parent == null ? "Other" : parent.getName());
    }

    private JSONArray query(Uri uri, String idColumn, String where) throws Exception {
        JSONArray out = new JSONArray();
        String[] cols = { idColumn, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.DATA };
        try (Cursor c = getContentResolver().query(uri, cols, where, null,
                MediaStore.Audio.Media.TITLE + " COLLATE NOCASE")) {
            while (c != null && c.moveToNext()) out.put(song(c.getString(0), c.getString(1), c.getString(2)));
        }
        return out;
    }

    private synchronized void release() {
        if (player != null) player.release();
        player = null;
        ready = false;
        wantPlay = false;
    }

    private class Bridge {
        @JavascriptInterface public void ask() {
            runOnUiThread(() -> {
                if (checkSelfPermission(permission()) == PackageManager.PERMISSION_GRANTED) js("onLibrary()");
                else requestPermissions(new String[]{ permission() }, 1);
            });
        }

        @JavascriptInterface public String library() {
            JSONObject result = new JSONObject();
            JSONArray playlists = new JSONArray();
            try {
                result.put("songs", query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        MediaStore.Audio.Media._ID, MediaStore.Audio.Media.IS_MUSIC + " != 0"));
                result.put("playlists", playlists);
                try (Cursor c = getContentResolver().query(MediaStore.Audio.Playlists.EXTERNAL_CONTENT_URI,
                        new String[]{ MediaStore.Audio.Playlists._ID, MediaStore.Audio.Playlists.NAME },
                        null, null, null)) {
                    while (c != null && c.moveToNext()) {
                        Uri members = MediaStore.Audio.Playlists.Members.getContentUri("external", c.getLong(0));
                        playlists.put(new JSONObject().put("name", c.getString(1))
                                .put("songs", query(members, MediaStore.Audio.Playlists.Members.AUDIO_ID, null)));
                    }
                }
            } catch (Exception ignored) { }
            return result.toString();
        }

        @JavascriptInterface public void load(String id) {
            synchronized (MainActivity.this) {
                release();
                try {
                    player = new MediaPlayer();
                    player.setDataSource(MainActivity.this, songUri(id));
                    player.setOnPreparedListener(p -> {
                        synchronized (MainActivity.this) {
                            if (p != player) return;
                            ready = true;
                            if (wantPlay) p.start();
                        }
                    });
                    player.setOnCompletionListener(p -> js("onEnded()"));
                    player.setOnErrorListener((p, w, e) -> true);
                    player.prepareAsync();
                } catch (Exception e) { release(); }
            }
        }

        @JavascriptInterface public void play() {
            synchronized (MainActivity.this) { wantPlay = true; if (ready) player.start(); }
        }

        @JavascriptInterface public void pause() {
            synchronized (MainActivity.this) { wantPlay = false; if (ready) player.pause(); }
        }

        @JavascriptInterface public void seek(int ms) {
            synchronized (MainActivity.this) { if (ready) player.seekTo(ms); }
        }

        @JavascriptInterface public String state() {
            synchronized (MainActivity.this) {
                if (!ready) return "[0,0,0]";
                return "[" + player.getCurrentPosition() + "," + player.getDuration() + ","
                        + (player.isPlaying() ? 1 : 0) + "]";
            }
        }

        @JavascriptInterface public String cover(String id) {
            MediaMetadataRetriever r = new MediaMetadataRetriever();
            try {
                r.setDataSource(MainActivity.this, songUri(id));
                byte[] art = r.getEmbeddedPicture();
                return art == null ? "" : "data:image/jpeg;base64," + Base64.encodeToString(art, Base64.NO_WRAP);
            } catch (Exception e) {
                return "";
            } finally {
                try { r.release(); } catch (Exception ignored) { }
            }
        }
    }

    @Override protected void onDestroy() { release(); web.destroy(); super.onDestroy(); }
}
