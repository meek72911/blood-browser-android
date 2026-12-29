package io.meek.bloodreader;

import java.nio.ByteBuffer;

/** Synchronous JNI callbacks. No native handles, addresses or page objects cross Binder. */
abstract class RetainedWorker {
    static {
        System.loadLibrary("bloodsession");
        System.loadLibrary("bloodreader_jni");
    }
    final native int runSession();
    abstract byte[] next(long[] fields) throws Exception;
    abstract ByteBuffer reserve(int bytes) throws Exception;
    abstract void complete(long generation,long sequence,int status,int[] metadata) throws Exception;
}
