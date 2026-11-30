#include <jni.h>
#include <stdint.h>
#include "chromaprint.h"

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_samuel_reconocedor_Huella_iniciar(JNIEnv*, jclass, jint rate, jint canales) {
    ChromaprintContext* c = chromaprint_new(CHROMAPRINT_ALGORITHM_DEFAULT);
    if (!c) {
        return 0;
    }
    if (!chromaprint_start(c, rate, canales)) {
        chromaprint_free(c);
        return 0;
    }
    return reinterpret_cast<jlong>(c);
}

JNIEXPORT jboolean JNICALL
Java_com_samuel_reconocedor_Huella_alimentar(JNIEnv* env, jclass, jlong ctx,
                                             jshortArray datos, jint cantidad) {
    if (!ctx) {
        return JNI_FALSE;
    }
    jshort* p = env->GetShortArrayElements(datos, nullptr);
    if (!p) {
        return JNI_FALSE;
    }
    int ok = chromaprint_feed(reinterpret_cast<ChromaprintContext*>(ctx),
                              reinterpret_cast<const int16_t*>(p), cantidad);
    env->ReleaseShortArrayElements(datos, p, JNI_ABORT);
    return ok ? JNI_TRUE : JNI_FALSE;
}

// Termina el cálculo, devuelve la huella y libera el contexto.
JNIEXPORT jstring JNICALL
Java_com_samuel_reconocedor_Huella_terminar(JNIEnv* env, jclass, jlong ctx) {
    if (!ctx) {
        return nullptr;
    }
    ChromaprintContext* c = reinterpret_cast<ChromaprintContext*>(ctx);
    jstring resultado = nullptr;
    if (chromaprint_finish(c)) {
        char* huella = nullptr;
        if (chromaprint_get_fingerprint(c, &huella) && huella) {
            resultado = env->NewStringUTF(huella);
            chromaprint_dealloc(huella);
        }
    }
    chromaprint_free(c);
    return resultado;
}

JNIEXPORT void JNICALL
Java_com_samuel_reconocedor_Huella_liberar(JNIEnv*, jclass, jlong ctx) {
    if (ctx) {
        chromaprint_free(reinterpret_cast<ChromaprintContext*>(ctx));
    }
}

}  // extern "C"
