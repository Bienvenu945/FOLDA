package com.folda.launcher;

import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Lightweight shared background executor with main-thread delivery. */
public final class AsyncTaskRunner {
    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private AsyncTaskRunner() {}

    public static void runBackground(Runnable task) {
        EXECUTOR.execute(task);
    }

    public static void runOnMain(Runnable task) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run();
        } else {
            MAIN.post(task);
        }
    }
}
