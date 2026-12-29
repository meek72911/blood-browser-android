package io.meek.bloodreader;

import android.content.Context;
import android.os.Looper;
import androidx.javascriptengine.IsolateStartupParameters;
import androidx.javascriptengine.JavaScriptIsolate;
import androidx.javascriptengine.JavaScriptSandbox;
import com.google.common.util.concurrent.ListenableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** No evaluate(String) entry. Only the immutable local document can run here. */
public final class PageIsolate implements LocalInteraction.Engine {
    private static final AtomicBoolean BUSY = new AtomicBoolean();
    private static final String NO_WEB = "String(['document','window','fetch','XMLHttpRequest','WebSocket','EventSource','navigator','location','localStorage','indexedDB'].every(k => !(k in globalThis)))";

    @Override public String click(Context app) throws Exception {
        if (Looper.myLooper()==Looper.getMainLooper() || !BUSY.compareAndSet(false,true)) return null;
        try {
            if (!JavaScriptSandbox.isSupported() || Thread.currentThread().isInterrupted()) return null;
            ListenableFuture<JavaScriptSandbox> binding=JavaScriptSandbox.createConnectedInstanceAsync(app);
            JavaScriptSandbox connected;
            try {
                connected=binding.get(3500,TimeUnit.MILLISECONDS);
            } catch (InterruptedException | java.util.concurrent.TimeoutException e) {
                binding.addListener(()->{
                    try { binding.get(0,TimeUnit.MILLISECONDS).close(); }
                    catch (Exception ignored) { }
                },Runnable::run);
                throw e;
            }
            try (JavaScriptSandbox sandbox=connected) {
                for (String required:new String[]{JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE,
                        JavaScriptSandbox.JS_FEATURE_ISOLATE_TERMINATION,
                        JavaScriptSandbox.JS_FEATURE_EVALUATE_WITHOUT_TRANSACTION_LIMIT,
                        JavaScriptSandbox.JS_FEATURE_PROMISE_RETURN})
                    if (!sandbox.isFeatureSupported(required)) return null;
                IsolateStartupParameters limits=new IsolateStartupParameters();
                limits.setMaxHeapSizeBytes(16L*1024*1024);
                limits.setMaxEvaluationReturnSizeBytes(256);
                try (JavaScriptIsolate realm=sandbox.createIsolate(limits)) {
                    if (!"true".equals(realm.evaluateJavaScriptAsync(NO_WEB).get(1,TimeUnit.SECONDS))) return null;
                    if (Thread.currentThread().isInterrupted()) return null;
                    return realm.evaluateJavaScriptAsync(LocalDocument.PROGRAM).get(1,TimeUnit.SECONDS);
                }
            }
        } finally { BUSY.set(false); }
    }
}
