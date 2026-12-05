package io.github.watchlink.healthsync;

import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** A claimed asynchronous slot must be released even when scheduling or linkage fails. */
public final class SessionWork {
    @FunctionalInterface public interface Task { void run() throws Throwable; }
    public static void submit(Executor worker, AtomicBoolean claimed, Task task, Consumer<Throwable> failed){
        try { worker.execute(()->{
            try { task.run(); } catch(Throwable error){claimed.set(false);failed.accept(error);}
        }); } catch(Throwable error){claimed.set(false);failed.accept(error);}
    }
    private SessionWork(){}
}
