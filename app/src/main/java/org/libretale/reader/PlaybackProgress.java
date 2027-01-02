package org.libretale.reader;

import java.util.List;
import org.libretale.reader.PlaybackEngine.Track;

final class PlaybackProgress {
    static final long UNKNOWN = -1;
    final long elapsed;
    final long remaining;
    final long duration;
    final long fragmentElapsed;
    final long fragmentRemaining;

    private PlaybackProgress(long elapsed, long remaining, long duration,
                             long fragmentElapsed, long fragmentRemaining) {
        this.elapsed = elapsed;
        this.remaining = remaining;
        this.duration = duration;
        this.fragmentElapsed = fragmentElapsed;
        this.fragmentRemaining = fragmentRemaining;
    }

    static PlaybackProgress calculate(List<Track> tracks, int current, long position, long fragmentDuration, long catalogDuration) {
        long before = total(tracks, 0, current);
        long after = total(tracks, current + 1, tracks.size());
        return at(before,after,position,fragmentDuration,catalogDuration);
    }

    // Only the current track's position changes on each playback tick.
    static final class Window {
        private Track current;
        private int index=-1, count;
        private long before, after;

        PlaybackProgress read(List<Track> tracks,int i,long position,long length,long catalogDuration) {
            if(current!=tracks.get(i) || index!=i || count!=tracks.size()) {
                current=tracks.get(i);
                index=i;
                count=tracks.size();
                before=total(tracks,0,i);
                after=total(tracks,i+1,count);
            }
            return at(before,after,position,length,catalogDuration);
        }
    }

    private static PlaybackProgress at(long before,long after,long position,long fragmentDuration,long catalogDuration) {
        long fragmentElapsed = Math.max(0, position);
        if (fragmentDuration > 0) fragmentElapsed = Math.min(fragmentElapsed, fragmentDuration);
        long fragmentRemaining = fragmentDuration > 0 ? fragmentDuration - fragmentElapsed : UNKNOWN;
        long elapsed = before >= 0 ? before + fragmentElapsed : UNKNOWN;
        long remaining = after >= 0 && fragmentRemaining >= 0 ? after + fragmentRemaining : UNKNOWN;
        long duration = elapsed >= 0 && remaining >= 0 ? elapsed + remaining : catalogDuration;
        if (duration > 0) {
            if (elapsed < 0 && remaining >= 0 && remaining <= duration) elapsed = duration - remaining;
            if (remaining < 0 && elapsed >= 0 && elapsed <= duration) remaining = duration - elapsed;
        }
        return new PlaybackProgress(elapsed, remaining, duration, fragmentElapsed, fragmentRemaining);
    }

    private static long total(List<Track> tracks, int from, int until) {
        long sum = 0;
        for (int i = from; i < until; i++) {
            int duration = tracks.get(i).duration;
            if (duration <= 0) return UNKNOWN;
            sum += duration;
        }
        return sum;
    }
}
