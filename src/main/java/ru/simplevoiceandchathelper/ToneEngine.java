package ru.simplevoiceandchathelper;

import ai.onnxruntime.*;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.function.Consumer;

final class ToneEngine implements AutoCloseable {
    private static final String LABELS = "абвгдеёжзийклмнопрстуфхцчшщъыьэюя ";
    private static final int CHUNK = 2400, STATE = 219729, BLANK = 34;
    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final OrtSession model;

    ToneEngine(Path path) throws OrtException {
        try (var options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(2);
            options.setInterOpNumThreads(1);
            model = env.createSession(path.toAbsolutePath().toString(), options);
        }
    }

    final class Stream {
        private short[] state = new short[STATE];
        private final int[] chunk = new int[CHUNK];
        private int size, previous = BLANK, quiet;
        private boolean speaking;
        private final StringBuilder text = new StringBuilder();

        Stream() throws OrtException {

            run(new int[CHUNK], ignored -> {});
        }

        void accept(int sample, Consumer<String> output) throws OrtException {
            chunk[size++] = sample;
            if (size == CHUNK) {
                run(chunk, output);
                size = 0;
            }
        }

        private void run(int[] samples, Consumer<String> output) throws OrtException {
            try (var signal = OnnxTensor.createTensor(env, IntBuffer.wrap(samples), new long[]{1, CHUNK, 1});
                 var memory = OnnxTensor.createTensor(env, ShortBuffer.wrap(state), new long[]{1, STATE}, OnnxJavaType.FLOAT16);
                 var result = model.run(java.util.Map.of("signal", signal, "state", memory))) {
                float[][][] probs = (float[][][]) result.get("logprobs").orElseThrow().getValue();
                var next = ((OnnxTensor) result.get("state_next").orElseThrow()).getShortBuffer();
                next.get(state);
                for (float[] frame : probs[0]) {

                    boolean speech = Math.exp(frame[33]) + Math.exp(frame[BLANK]) <= 0.9;
                    if (speech) { speaking = true; quiet = 0; }
                    else if (speaking) quiet++;
                    int best = 0;
                    for (int j = 1; j < frame.length; j++) if (frame[j] > frame[best]) best = j;
                    if (best != previous && best < LABELS.length()) text.append(LABELS.charAt(best));
                    previous = best;
                    if (speaking && quiet >= 20) emit(output);
                }
            }
        }

        private void emit(Consumer<String> output) {
            String phrase = text.toString().strip();
            if (speaking && !phrase.isEmpty()) output.accept(phrase);
            text.setLength(0);
            speaking = false;
            quiet = 0;
            previous = BLANK;
        }

        void finish(Consumer<String> output) throws OrtException {
            Arrays.fill(chunk, size, CHUNK, 0);
            run(chunk, output);
            run(new int[CHUNK], output);
            emit(output);
        }
    }

    Stream stream() throws OrtException { return new Stream(); }
    @Override public void close() throws OrtException { model.close(); }
}
