// Vertices posed by their bones (src/engine/Gfx/Mesh.cs, UploadSkinned): positions and normals written
// into the interleaved vertices the GPU gets; the rest of each vertex is already there.
#include <stdint.h>
#include <string.h>

typedef struct { float p[3], n[3]; uint8_t rest[40]; } Vertex;          // 64 bytes: Mesh.cs, GpuVertex
typedef struct { float w[4]; int32_t bone[4]; } Weight;                 // UnityEngine.BoneWeight

_Static_assert(sizeof(Vertex) == 64, "Vertex");
_Static_assert(sizeof(Weight) == 32, "Weight");

// bones: Matrix4x4, column by column; normals may be NULL (they are then zero, as before)
__attribute__((visibility("default")))
void ff9_skin(Vertex* to, int n, const float (*pos)[3], const float (*normals)[3], const Weight* weights, const float (*bones)[16], int count) {
    for (int i = 0; i < n; i++) {
        const Weight* w = &weights[i];
        float m[12] = {0};      // the weighted bones' upper three rows
        for (int k = 0; k < 4; k++) {
            float f = w->w[k];
            int b = w->bone[k];
            if (!(f > 0) || b < 0 || b >= count) continue;
            const float* s = bones[b];
            for (int c = 0; c < 4; c++)
                for (int r = 0; r < 3; r++) m[c * 3 + r] += s[c * 4 + r] * f;
        }
        const float* v = pos[i];
        for (int r = 0; r < 3; r++) to[i].p[r] = m[r] * v[0] + m[3 + r] * v[1] + m[6 + r] * v[2] + m[9 + r];
        if (normals) {
            const float* q = normals[i];
            for (int r = 0; r < 3; r++) to[i].n[r] = m[r] * q[0] + m[3 + r] * q[1] + m[6 + r] * q[2];
        } else memset(to[i].n, 0, sizeof to[i].n);
    }
}
