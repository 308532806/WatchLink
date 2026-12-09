package io.github.watchlink.healthsync;

import java.util.function.BooleanSupplier;

/** One import window. Once local-only is requested, every later write in this window keeps it. */
final class CloudWriteWindow {
    interface Publisher {
        void protect(SyncBatch batch) throws Exception;
    }

    interface Task {
        void run() throws Exception;
    }

    interface Transaction {
        void run(Task task) throws Exception;
    }

    private static final class ProtectionRequired extends RuntimeException {}

    private final SyncBatch batch;
    private boolean localOnly;
    private boolean published;

    CloudWriteWindow(SyncBatch batch) {
        this.batch = batch;
    }

    void beforeWrite(boolean uploadsAllowed, SyncBatch additionalRows, Publisher policy) throws Exception {
        if (!uploadsAllowed) localOnly = true;
        if (!localOnly) return;
        if (!published) {
            policy.protect(batch);
            published = true;
        }
        if (additionalRows != null) policy.protect(additionalRows);
    }

    void inTransaction(BooleanSupplier uploadsAllowed, SyncBatch additionalRows, Publisher policy,
            Transaction transaction, Task guard, Task write) throws Exception {
        while (true) {
            guard.run();
            beforeWrite(uploadsAllowed.getAsBoolean(), additionalRows, policy);
            try {
                transaction.run(() -> {
                    guard.run();
                    requirePublishedIfDisabled(uploadsAllowed);
                    write.run();
                    guard.run();
                    requirePublishedIfDisabled(uploadsAllowed);
                });
                return;
            } catch (ProtectionRequired rolledBack) {
                // The Room lock has been released. The latched opt-out makes the next attempt
                // publish every affected row before taking the lock again.
            }
        }
    }

    private void requirePublishedIfDisabled(BooleanSupplier uploadsAllowed) {
        if (!published && !uploadsAllowed.getAsBoolean()) {
            localOnly = true;
            throw new ProtectionRequired();
        }
    }
}
