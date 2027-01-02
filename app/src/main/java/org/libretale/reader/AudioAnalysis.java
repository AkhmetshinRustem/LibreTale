package org.libretale.reader;

import android.media.*;
import java.io.File;
import java.nio.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Analyse decoded PCM without modifying the recording or its timeline. */
final class AudioAnalysis {
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    final List<int[]> gaps = new ArrayList<>();
    float gain = 1f;
    private long energy, samples;
    private int quiet = -1;

    static Future<?> start(File file, Consumer<AudioAnalysis> ready) {
        return worker.submit(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            MediaExtractor extractor = new MediaExtractor();
            MediaCodec decoder = null;
            try {
                extractor.setDataSource(file.getAbsolutePath());
                int track = 0;
                while (track < extractor.getTrackCount() &&
                        !extractor.getTrackFormat(track).getString(MediaFormat.KEY_MIME).startsWith("audio/")) track++;
                if (track == extractor.getTrackCount()) return;
                extractor.selectTrack(track);
                MediaFormat input = extractor.getTrackFormat(track);
                decoder = MediaCodec.createDecoderByType(input.getString(MediaFormat.KEY_MIME));
                decoder.configure(input,null,null,0);
                decoder.start();
                MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                boolean eof = false;
                AudioAnalysis data = new AudioAnalysis();
                long last = android.os.SystemClock.elapsedRealtime();
                while (!Thread.currentThread().isInterrupted()) {
                    int index = eof ? -1 : decoder.dequeueInputBuffer(5000);
                    if (index >= 0) {
                        int length = extractor.readSampleData(decoder.getInputBuffer(index),0);
                        eof = length < 0;
                        decoder.queueInputBuffer(index,0,Math.max(0,length),eof ? 0 : extractor.getSampleTime(),
                                eof ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                        if (!eof) extractor.advance();
                    }
                    int out = decoder.dequeueOutputBuffer(info,5000);
                    if (out >= 0) {
                        last = android.os.SystemClock.elapsedRealtime();
                        if (info.size > 0) {
                            if (decoder.getOutputFormat(out).getInteger(MediaFormat.KEY_PCM_ENCODING,
                                    AudioFormat.ENCODING_PCM_16BIT) != AudioFormat.ENCODING_PCM_16BIT) return;
                            ByteBuffer pcm = decoder.getOutputBuffer(out).order(ByteOrder.nativeOrder());
                            data.accept(pcm.asShortBuffer(),(int)(info.presentationTimeUs/1000));
                        }
                        decoder.releaseOutputBuffer(out,false);
                        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0) break;
                    } else if (android.os.SystemClock.elapsedRealtime()-last > 5000) return;
                }
                if (!Thread.currentThread().isInterrupted()) {
                    data.finish();
                    ready.accept(data);
                }
            } catch (Exception unsupported) {
                // Continue normal playback when the optional analysis codec is unavailable.
            } finally {
                if (decoder != null) decoder.release();
                extractor.release();
            }
        });
    }

    void accept(ShortBuffer pcm,int ms) {
        int count = pcm.remaining(), peak = 0;
        long sum = 0;
        while (pcm.hasRemaining()) {
            int sample = pcm.get();
            peak = Math.max(peak,Math.abs(sample));
            sum += sample*sample;
        }
        if (peak < 100) {
            if (quiet < 0) quiet = ms;
        } else {
            energy += sum;
            samples += count;
            if (quiet >= 0 && ms-quiet >= 3000) gaps.add(new int[]{quiet+350,ms-350});
            quiet = -1;
        }
    }

    void finish() {
        if (samples > 0 && energy > 0)
            gain = (float)Math.max(0.25,Math.min(1,3200/Math.sqrt((double)energy/samples)));
    }
}
