package ti4.service.combat.sim;

import java.util.random.RandomGenerator;

/**
 * Test-only {@link RandomGenerator} that returns a predetermined sequence of d10 face values
 * (1-10). Only {@code nextInt(10)} is supported — the simulator's documented dice contract —
 * and any other randomness request fails the test. Running past the end of the script throws,
 * and {@link #remaining()} lets tests assert every scripted die was consumed.
 */
final class ScriptedRandomGenerator implements RandomGenerator {

    private final int[] faces;
    private int cursor;

    ScriptedRandomGenerator(int... faces) {
        for (int face : faces) {
            if (face < 1 || face > 10) {
                throw new IllegalArgumentException("d10 faces must be within [1, 10], got " + face);
            }
        }
        this.faces = faces.clone();
    }

    @Override
    public int nextInt(int bound) {
        if (bound != 10) {
            throw new IllegalStateException("Simulator must only roll d10s (nextInt(10)), got bound " + bound);
        }
        if (cursor >= faces.length) {
            throw new IllegalStateException("Dice script exhausted after " + faces.length + " rolls");
        }
        return faces[cursor++] - 1;
    }

    @Override
    public long nextLong() {
        throw new UnsupportedOperationException("Only nextInt(10) is scripted");
    }

    /** Number of scripted dice not yet rolled. */
    int remaining() {
        return faces.length - cursor;
    }
}
