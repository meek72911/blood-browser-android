// One JNI frame for a synchronously borrowed C transport, owned by the isolated worker.
// Each callback pops its local references before returning, including on exceptions.
#include <jni.h>
#include <string.h>
#include "session.h"
#include "reader_session/transport.h"

struct owner {
    JNIEnv *env;
    jobject self;
    jmethodID next, reserve, complete;
};

static int32_t take(void *opaque, uint64_t *header, size_t fields, uint8_t *html, size_t capacity) {
    struct owner *owner = opaque;
    JNIEnv *e = owner->env;
    if (fields != 9 || capacity != 65536 || (*e)->PushLocalFrame(e, 4) < 0) return -1;
    int rc = -1;
    jlongArray a = (*e)->NewLongArray(e, 9);
    if (!a) goto done;
    jbyteArray data = (*e)->CallObjectMethod(e, owner->self, owner->next, a);
    if ((*e)->ExceptionCheck(e)) goto done;
    if (!data) { rc=0; goto done; }
    jlong h[9];
    (*e)->GetLongArrayRegion(e, a, 0, 9, h);
    if ((*e)->ExceptionCheck(e)) goto done;
    for (int i=0;i<9;i++) {
        if (h[i]<0) goto done;
        header[i]=(uint64_t)h[i];
    }
    jsize n=(*e)->GetArrayLength(e,data);
    if ((size_t)n>capacity || (uint64_t)n!=header[8]) goto done;
    if (n) (*e)->GetByteArrayRegion(e,data,0,n,(jbyte *)html);
    if (!(*e)->ExceptionCheck(e)) rc=1;
done:
    (*e)->PopLocalFrame(e,NULL);
    return rc;
}

static int32_t send_result(void *opaque, uint64_t generation, uint64_t sequence, int32_t status,
                           const uint32_t *meta, size_t count, const uint8_t *pixels, size_t length) {
    struct owner *owner = opaque;
    JNIEnv *e=owner->env;
    if ((*e)->PushLocalFrame(e, 4)<0) return -1;
    int rc=-1;
    jintArray a=NULL;
    if (status>0) {
        if (!pixels || !meta || count!=4 || length!=(size_t)status || length>12000000) goto done;
        jobject buffer=(*e)->CallObjectMethod(e,owner->self,owner->reserve,(jint)status);
        if ((*e)->ExceptionCheck(e) || !buffer) goto done;
        void *out=(*e)->GetDirectBufferAddress(e,buffer);
        if (!out || (*e)->GetDirectBufferCapacity(e,buffer)!=(jlong)length) goto done;
        memcpy(out,pixels,length);
        a=(*e)->NewIntArray(e,4);
        if (!a) goto done;
        jint words[4]={(jint)meta[0],(jint)meta[1],(jint)meta[2],(jint)meta[3]};
        (*e)->SetIntArrayRegion(e,a,0,4,words);
        if ((*e)->ExceptionCheck(e)) goto done;
    }
    (*e)->CallVoidMethod(e,owner->self,owner->complete,(jlong)generation,(jlong)sequence,(jint)status,a);
    if (!(*e)->ExceptionCheck(e)) rc=0;
done:
    (*e)->PopLocalFrame(e,NULL);
    return rc;
}

JNIEXPORT jint JNICALL Java_io_meek_bloodreader_RetainedWorker_runSession(JNIEnv *e,jobject self) {
    jclass c=(*e)->GetObjectClass(e,self);
    if (!c) return -30;
    struct owner owner={.env=e,.self=self};
    owner.next=(*e)->GetMethodID(e,c,"next","([J)[B");
    if (!owner.next) return -31;
    owner.reserve=(*e)->GetMethodID(e,c,"reserve","(I)Ljava/nio/ByteBuffer;");
    if (!owner.reserve) return -32;
    owner.complete=(*e)->GetMethodID(e,c,"complete","(JJI[I)V");
    if (!owner.complete) return -33;
    const struct transport t={&owner,take,send_result};
    if (blood_thread_enter()!=0) return -34;
    int rc=blood_reader_session_loop((const uint8_t *)&t);
    int trap=blood_last_trap_code();
    blood_thread_leave();
    return trap ? -35 : rc;
}
