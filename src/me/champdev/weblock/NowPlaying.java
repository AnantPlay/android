package me.champdev.weblock;

import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;

import androidx.media3.common.C;
import androidx.media3.common.Player;

/**
 * Tells Android TV what the player is playing, through a media session: the standard way video apps report "now playing".
 * Used in the TV app only. Home screens (Continue watching rows), the system's media controls and voice assistants read the title, the episode,
 * the length, the position and whether it plays; their play, pause and seek requests go to the player. The remote's keys
 * in the player work as before (the player handles them first). Nothing leaves the device: the session is only visible
 * to apps on it that are allowed to see media sessions.
 */
final class NowPlaying implements Player.Listener {
    private static final long ACTIONS = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
        | PlaybackState.ACTION_STOP | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_FAST_FORWARD | PlaybackState.ACTION_REWIND;
    private static final long JUMP_MS = 10_000;

    private final MediaSession session;
    private final Player player;
    private String title = "", subtitle = "";
    private long duration = C.TIME_UNSET;

    NowPlaying(Context c, Player player) {
        this.player = player;
        session = new MediaSession(c, "AnantPlay player");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { player.play(); }
            @Override public void onPause() { player.pause(); }
            @Override public void onStop() { player.pause(); }
            @Override public void onSeekTo(long ms) { player.seekTo(Math.max(0, ms)); }
            @Override public void onFastForward() { player.seekTo(player.getCurrentPosition() + JUMP_MS); }
            @Override public void onRewind() { player.seekTo(Math.max(0, player.getCurrentPosition() - JUMP_MS)); }
        });
        player.addListener(this);
        refresh();
        session.setActive(true);
    }

    /** The title shown in the player, and the line under it for a series ("Season 1 · Episode 3", or "" for a film). */
    void describe(CharSequence title, String subtitle) {
        String t = title == null ? "" : title.toString().trim(), s = subtitle == null ? "" : subtitle.trim();
        if (t.equals(this.title) && s.equals(this.subtitle)) return;
        this.title = t;
        this.subtitle = s;
        metadata();
    }

    @Override public void onEvents(Player p, Player.Events events) { refresh(); }

    private void refresh() {
        long d = player.isCurrentMediaItemLive() ? C.TIME_UNSET : player.getDuration();
        if (d != duration) { duration = d; metadata(); }
        int s = player.getPlaybackState();
        boolean playing = player.isPlaying(), live = duration == C.TIME_UNSET;
        int state = s == Player.STATE_ENDED ? PlaybackState.STATE_STOPPED
            : s == Player.STATE_IDLE ? (player.getPlayerError() != null ? PlaybackState.STATE_ERROR : PlaybackState.STATE_NONE)
            : playing ? PlaybackState.STATE_PLAYING
            : s == Player.STATE_BUFFERING && player.getPlayWhenReady() ? PlaybackState.STATE_BUFFERING
            : PlaybackState.STATE_PAUSED;
        float speed = playing ? player.getPlaybackParameters().speed : 0f;
        long position = live ? PlaybackState.PLAYBACK_POSITION_UNKNOWN : Math.max(0, player.getCurrentPosition());
        session.setPlaybackState(new PlaybackState.Builder().setActions(ACTIONS).setState(state, position, speed).build());
    }

    private void metadata() {
        MediaMetadata.Builder m = new MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, title);
        if (!subtitle.isEmpty()) m.putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, subtitle);
        if (duration != C.TIME_UNSET && duration > 0) m.putLong(MediaMetadata.METADATA_KEY_DURATION, duration);
        session.setMetadata(m.build());
    }

    /** The player is going away: the session ends with it. */
    void release() {
        player.removeListener(this);
        session.setActive(false);
        session.release();
    }
}
