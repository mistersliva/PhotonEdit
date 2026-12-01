package android.opengl;

/** Матрицы 4×4 по столбцам, как в Android. */
public final class Matrix {
    private Matrix() {}

    public static void setIdentityM(float[] m, int o) { for (int i = 0; i < 16; i++) m[o + i] = i % 5 == 0 ? 1f : 0f; }

    public static void translateM(float[] m, int o, float x, float y, float z) {
        for (int i = 0; i < 4; i++) m[o + 12 + i] += m[o + i] * x + m[o + 4 + i] * y + m[o + 8 + i] * z;
    }

    public static void scaleM(float[] m, int o, float x, float y, float z) {
        for (int i = 0; i < 4; i++) { m[o + i] *= x; m[o + 4 + i] *= y; m[o + 8 + i] *= z; }
    }

    /** Только вокруг Z, других поворотов в композиторе нет. */
    public static void rotateM(float[] m, int o, float a, float x, float y, float z) {
        float c = (float) Math.cos(Math.toRadians(a)), s = (float) Math.sin(Math.toRadians(a)) * z;
        for (int i = 0; i < 4; i++) {
            float p = m[o + i], q = m[o + 4 + i];
            m[o + i] = p * c + q * s;
            m[o + 4 + i] = q * c - p * s;
        }
    }

    public static void orthoM(float[] m, int o, float l, float r, float b, float t, float n, float f) {
        setIdentityM(m, o);
        m[o] = 2f / (r - l); m[o + 5] = 2f / (t - b); m[o + 10] = -2f / (f - n);
        m[o + 12] = -(r + l) / (r - l); m[o + 13] = -(t + b) / (t - b); m[o + 14] = -(f + n) / (f - n);
    }

    public static void multiplyMM(float[] res, int ro, float[] a, int ao, float[] b, int bo) {
        float[] t = new float[16];
        for (int c = 0; c < 4; c++) for (int i = 0; i < 4; i++) {
            float s = 0;
            for (int k = 0; k < 4; k++) s += a[ao + k * 4 + i] * b[bo + c * 4 + k];
            t[c * 4 + i] = s;
        }
        System.arraycopy(t, 0, res, ro, 16);
    }
}
