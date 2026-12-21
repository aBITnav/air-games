// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package android.opengl;

public class Matrix {

    public static void setIdentityM(float[] sm, int smOffset) {
        for (int i = 0; i < 16; i++) sm[smOffset + i] = 0f;
        sm[smOffset] = 1f;
        sm[smOffset + 5] = 1f;
        sm[smOffset + 10] = 1f;
        sm[smOffset + 15] = 1f;
    }

    public static void translateM(float[] m, int mOffset, float x, float y, float z) {
        for (int i = 0; i < 4; i++) {
            int mi = mOffset + i;
            m[mi + 12] += m[mi] * x + m[mi + 4] * y + m[mi + 8] * z;
        }
    }

    public static void scaleM(float[] m, int mOffset, float x, float y, float z) {
        for (int i = 0; i < 4; i++) {
            int mi = mOffset + i;
            m[mi] *= x;
            m[mi + 4] *= y;
            m[mi + 8] *= z;
        }
    }

    public static void rotateM(float[] m, int mOffset, float a, float x, float y, float z) {
        float[] rm = new float[16];
        setRotateM(rm, 0, a, x, y, z);
        float[] tmp = new float[16];
        multiplyMM(tmp, 0, m, mOffset, rm, 0);
        System.arraycopy(tmp, 0, m, mOffset, 16);
    }

    public static void setRotateM(float[] rm, int rmOffset, float a, float x, float y, float z) {
        rm[rmOffset + 3] = 0f;
        rm[rmOffset + 7] = 0f;
        rm[rmOffset + 11] = 0f;
        rm[rmOffset + 12] = 0f;
        rm[rmOffset + 13] = 0f;
        rm[rmOffset + 14] = 0f;
        rm[rmOffset + 15] = 1f;
        double rad = a * (Math.PI / 180.0);
        float s = (float) Math.sin(rad);
        float c = (float) Math.cos(rad);
        if (x == 1f && y == 0f && z == 0f) {
            rm[rmOffset + 5] = c; rm[rmOffset + 10] = c;
            rm[rmOffset + 6] = s; rm[rmOffset + 9] = -s;
            rm[rmOffset + 1] = 0f; rm[rmOffset + 2] = 0f;
            rm[rmOffset + 4] = 0f; rm[rmOffset + 8] = 0f;
            rm[rmOffset + 0] = 1f;
        } else if (x == 0f && y == 1f && z == 0f) {
            rm[rmOffset + 0] = c; rm[rmOffset + 10] = c;
            rm[rmOffset + 8] = s; rm[rmOffset + 2] = -s;
            rm[rmOffset + 1] = 0f; rm[rmOffset + 4] = 0f;
            rm[rmOffset + 6] = 0f; rm[rmOffset + 9] = 0f;
            rm[rmOffset + 5] = 1f;
        } else if (x == 0f && y == 0f && z == 1f) {
            rm[rmOffset + 0] = c; rm[rmOffset + 5] = c;
            rm[rmOffset + 1] = s; rm[rmOffset + 4] = -s;
            rm[rmOffset + 2] = 0f; rm[rmOffset + 6] = 0f;
            rm[rmOffset + 8] = 0f; rm[rmOffset + 9] = 0f;
            rm[rmOffset + 10] = 1f;
        } else {
            float len = (float) Math.sqrt(x * x + y * y + z * z);
            if (len != 1f && len > 1e-6f) {
                float recip = 1f / len;
                x *= recip; y *= recip; z *= recip;
            }
            float nc = 1f - c;
            float xy = x * y, yz = y * z, zx = z * x;
            float xs = x * s, ys = y * s, zs = z * s;
            rm[rmOffset + 0] = x * x * nc + c;
            rm[rmOffset + 4] = xy * nc - zs;
            rm[rmOffset + 8] = zx * nc + ys;
            rm[rmOffset + 1] = xy * nc + zs;
            rm[rmOffset + 5] = y * y * nc + c;
            rm[rmOffset + 9] = yz * nc - xs;
            rm[rmOffset + 2] = zx * nc - ys;
            rm[rmOffset + 6] = yz * nc + xs;
            rm[rmOffset + 10] = z * z * nc + c;
        }
    }

    public static void multiplyMM(float[] result, int resultOffset, float[] lhs, int lhsOffset, float[] rhs, int rhsOffset) {
        for (int c = 0; c < 4; c++) {
            float r0 = rhs[rhsOffset + c * 4];
            float r1 = rhs[rhsOffset + c * 4 + 1];
            float r2 = rhs[rhsOffset + c * 4 + 2];
            float r3 = rhs[rhsOffset + c * 4 + 3];
            for (int r = 0; r < 4; r++) {
                result[resultOffset + c * 4 + r] =
                    lhs[lhsOffset + r] * r0 +
                    lhs[lhsOffset + 4 + r] * r1 +
                    lhs[lhsOffset + 8 + r] * r2 +
                    lhs[lhsOffset + 12 + r] * r3;
            }
        }
    }

    public static void multiplyMV(float[] resultVec, int resultVecOffset, float[] lhsMat, int lhsMatOffset, float[] rhsVec, int rhsVecOffset) {
        float x = rhsVec[rhsVecOffset];
        float y = rhsVec[rhsVecOffset + 1];
        float z = rhsVec[rhsVecOffset + 2];
        float w = rhsVec[rhsVecOffset + 3];
        for (int r = 0; r < 4; r++) {
            resultVec[resultVecOffset + r] =
                lhsMat[lhsMatOffset + r] * x +
                lhsMat[lhsMatOffset + 4 + r] * y +
                lhsMat[lhsMatOffset + 8 + r] * z +
                lhsMat[lhsMatOffset + 12 + r] * w;
        }
    }

    public static void perspectiveM(float[] m, int offset, float fovy, float aspect, float zNear, float zFar) {
        float f = 1f / (float) Math.tan(fovy * (Math.PI / 360.0));
        float rangeReciprocal = 1f / (zNear - zFar);
        m[offset + 0] = f / aspect;
        m[offset + 1] = 0f; m[offset + 2] = 0f; m[offset + 3] = 0f;
        m[offset + 4] = 0f;
        m[offset + 5] = f;
        m[offset + 6] = 0f; m[offset + 7] = 0f;
        m[offset + 8] = 0f; m[offset + 9] = 0f;
        m[offset + 10] = (zFar + zNear) * rangeReciprocal;
        m[offset + 11] = -1f;
        m[offset + 12] = 0f; m[offset + 13] = 0f;
        m[offset + 14] = 2f * zFar * zNear * rangeReciprocal;
        m[offset + 15] = 0f;
    }

    public static void setLookAtM(
        float[] rm, int rmOffset,
        float eyeX, float eyeY, float eyeZ,
        float centerX, float centerY, float centerZ,
        float upX, float upY, float upZ
    ) {
        float fx = centerX - eyeX;
        float fy = centerY - eyeY;
        float fz = centerZ - eyeZ;
        float rlf = 1f / Math.max(1e-6f, (float) Math.sqrt(fx * fx + fy * fy + fz * fz));
        fx *= rlf; fy *= rlf; fz *= rlf;

        float sx = fy * upZ - fz * upY;
        float sy = fz * upX - fx * upZ;
        float sz = fx * upY - fy * upX;
        float rls = 1f / Math.max(1e-6f, (float) Math.sqrt(sx * sx + sy * sy + sz * sz));
        sx *= rls; sy *= rls; sz *= rls;

        float ux = sy * fz - sz * fy;
        float uy = sz * fx - sx * fz;
        float uz = sx * fy - sy * fx;

        rm[rmOffset + 0] = sx;  rm[rmOffset + 1] = ux;  rm[rmOffset + 2] = -fx; rm[rmOffset + 3] = 0f;
        rm[rmOffset + 4] = sy;  rm[rmOffset + 5] = uy;  rm[rmOffset + 6] = -fy; rm[rmOffset + 7] = 0f;
        rm[rmOffset + 8] = sz;  rm[rmOffset + 9] = uz;  rm[rmOffset + 10] = -fz; rm[rmOffset + 11] = 0f;
        rm[rmOffset + 12] = 0f; rm[rmOffset + 13] = 0f; rm[rmOffset + 14] = 0f;  rm[rmOffset + 15] = 1f;
        translateM(rm, rmOffset, -eyeX, -eyeY, -eyeZ);
    }

    public static boolean invertM(float[] mInv, int mInvOffset, float[] m, int mOffset) {
        float m0 = m[mOffset + 0], m1 = m[mOffset + 1], m2 = m[mOffset + 2], m3 = m[mOffset + 3];
        float m4 = m[mOffset + 4], m5 = m[mOffset + 5], m6 = m[mOffset + 6], m7 = m[mOffset + 7];
        float m8 = m[mOffset + 8], m9 = m[mOffset + 9], m10 = m[mOffset + 10], m11 = m[mOffset + 11];
        float m12 = m[mOffset + 12], m13 = m[mOffset + 13], m14 = m[mOffset + 14], m15 = m[mOffset + 15];

        float i0 = m5 * m10 * m15 - m5 * m11 * m14 - m9 * m6 * m15 + m9 * m7 * m14 + m13 * m6 * m11 - m13 * m7 * m10;
        float i4 = -m4 * m10 * m15 + m4 * m11 * m14 + m8 * m6 * m15 - m8 * m7 * m14 - m12 * m6 * m11 + m12 * m7 * m10;
        float i8 = m4 * m9 * m15 - m4 * m11 * m13 - m8 * m5 * m15 + m8 * m7 * m13 + m12 * m5 * m11 - m12 * m7 * m9;
        float i12 = -m4 * m9 * m14 + m4 * m10 * m13 + m8 * m5 * m14 - m8 * m6 * m13 - m12 * m5 * m10 + m12 * m6 * m9;
        float i1 = -m1 * m10 * m15 + m1 * m11 * m14 + m9 * m2 * m15 - m9 * m3 * m14 - m13 * m2 * m11 + m13 * m3 * m10;
        float i5 = m0 * m10 * m15 - m0 * m11 * m14 - m8 * m2 * m15 + m8 * m3 * m14 + m12 * m2 * m11 - m12 * m3 * m10;
        float i9 = -m0 * m9 * m15 + m0 * m11 * m13 + m8 * m1 * m15 - m8 * m3 * m13 - m12 * m1 * m11 + m12 * m3 * m9;
        float i13 = m0 * m9 * m14 - m0 * m10 * m13 - m8 * m1 * m14 + m8 * m2 * m13 + m12 * m1 * m10 - m12 * m2 * m9;
        float i2 = m1 * m6 * m15 - m1 * m7 * m14 - m5 * m2 * m15 + m5 * m3 * m14 + m13 * m2 * m7 - m13 * m3 * m6;
        float i6 = -m0 * m6 * m15 + m0 * m7 * m14 + m4 * m2 * m15 - m4 * m3 * m14 - m12 * m2 * m7 + m12 * m3 * m6;
        float i10 = m0 * m5 * m15 - m0 * m7 * m13 - m4 * m1 * m15 + m4 * m3 * m13 + m12 * m1 * m7 - m12 * m3 * m5;
        float i14 = -m0 * m5 * m14 + m0 * m6 * m13 + m4 * m1 * m14 - m4 * m2 * m13 - m12 * m1 * m6 + m12 * m2 * m5;
        float i3 = -m1 * m6 * m11 + m1 * m7 * m10 + m5 * m2 * m11 - m5 * m3 * m10 - m9 * m2 * m7 + m9 * m3 * m6;
        float i7 = m0 * m6 * m11 - m0 * m7 * m10 - m4 * m2 * m11 + m4 * m3 * m10 + m8 * m2 * m7 - m8 * m3 * m6;
        float i11 = -m0 * m5 * m11 + m0 * m7 * m9 + m4 * m1 * m11 - m4 * m3 * m9 - m8 * m1 * m7 + m8 * m3 * m5;
        float i15 = m0 * m5 * m10 - m0 * m6 * m9 - m4 * m1 * m10 + m4 * m2 * m9 + m8 * m1 * m6 - m8 * m2 * m5;

        float det = m0 * i0 + m1 * i4 + m2 * i8 + m3 * i12;
        if (Math.abs(det) < 1e-12f) return false;
        float invDet = 1f / det;
        mInv[mInvOffset + 0] = i0 * invDet; mInv[mInvOffset + 1] = i1 * invDet;
        mInv[mInvOffset + 2] = i2 * invDet; mInv[mInvOffset + 3] = i3 * invDet;
        mInv[mInvOffset + 4] = i4 * invDet; mInv[mInvOffset + 5] = i5 * invDet;
        mInv[mInvOffset + 6] = i6 * invDet; mInv[mInvOffset + 7] = i7 * invDet;
        mInv[mInvOffset + 8] = i8 * invDet; mInv[mInvOffset + 9] = i9 * invDet;
        mInv[mInvOffset + 10] = i10 * invDet; mInv[mInvOffset + 11] = i11 * invDet;
        mInv[mInvOffset + 12] = i12 * invDet; mInv[mInvOffset + 13] = i13 * invDet;
        mInv[mInvOffset + 14] = i14 * invDet; mInv[mInvOffset + 15] = i15 * invDet;
        return true;
    }
}
