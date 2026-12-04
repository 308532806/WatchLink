package io.github.watchlink.healthsync;

import androidx.annotation.RequiresApi;
import android.app.BroadcastOptions;
import android.content.Context;
import android.content.Intent;
import android.os.*;
import io.github.watchlink.BuildConfig;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** No provider, files, resident owner process or unrestricted health-data broadcast. */
public final class HealthSyncTransport {
    public static final String PULL = BuildConfig.APPLICATION_ID + ".healthsync.PULL_V1";
    @RequiresApi(34)
    public static SyncBatch pull(Context app, int mask) throws Exception {
        int sourceUid = app.getPackageManager().getApplicationInfo(HealthSyncConfig.HUAWEI, 0).uid;
        String nonce = UUID.randomUUID().toString();
        long deadline = SystemClock.elapsedRealtime() + 90_000;
        CompletableFuture<byte[]> result = new CompletableFuture<>();
        ChunkAccumulator chunks = new ChunkAccumulator();
        Binder callback = new Binder() {
            @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                if (Binder.getCallingUid() != sourceUid || SystemClock.elapsedRealtime() > deadline || result.isDone()) return false;
                try {
                    if (!nonce.equals(data.readString())) return false;
                    if (code == 1) {
                        if (data.dataAvail() > ChunkAccumulator.CHUNK_SIZE + 32) return false;
                        int index = data.readInt(); byte[] chunk = data.createByteArray();
                        data.enforceNoDataAvail(); chunks.append(index, chunk);
                    } else if (code == 2) {
                        int count = data.readInt(); data.enforceNoDataAvail(); result.complete(chunks.finish(count));
                    } else if (code == 3) {
                        data.enforceNoDataAvail(); result.completeExceptionally(new IllegalStateException("SOURCE_READ_FAILED"));
                    } else return false;
                    if (reply != null) reply.writeNoException();
                    return true;
                } catch (Exception invalid) { result.completeExceptionally(new IllegalStateException("INVALID_SOURCE_REPLY")); return false; }
            }
        };
        Bundle extras = new Bundle(); extras.putBinder("reply", callback); extras.putString("nonce", nonce); extras.putInt("mask", mask);
        BroadcastOptions options = BroadcastOptions.makeBasic(); options.setShareIdentityEnabled(true);
        app.sendBroadcast(new Intent(PULL).setPackage(HealthSyncConfig.HUAWEI).putExtras(extras)
                .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY), null, options.toBundle());
        try { return SyncBatch.decode(result.get(90, TimeUnit.SECONDS)); }
        finally { result.cancel(false); }
    }
    public static void send(IBinder reply, String nonce, SyncBatch batch) throws Exception {
        byte[] bytes = batch.encode(); int count = 0;
        for (int offset=0; offset<bytes.length; offset+=ChunkAccumulator.CHUNK_SIZE) {
            Parcel data = Parcel.obtain(), ack = Parcel.obtain();
            try {
                data.writeString(nonce); data.writeInt(count++);
                data.writeByteArray(Arrays.copyOfRange(bytes, offset, Math.min(bytes.length, offset+ChunkAccumulator.CHUNK_SIZE)));
                if (!reply.transact(1, data, ack, 0)) throw new IllegalStateException("TARGET_SESSION_EXPIRED");
                ack.readException();
            } finally { data.recycle(); ack.recycle(); }
        }
        Parcel data = Parcel.obtain(), ack = Parcel.obtain();
        try { data.writeString(nonce); data.writeInt(count); if (!reply.transact(2, data, ack, 0)) throw new IllegalStateException("TARGET_SESSION_EXPIRED"); ack.readException(); }
        finally { data.recycle(); ack.recycle(); }
    }
    public static void fail(IBinder reply, String nonce) {
        Parcel data = Parcel.obtain();
        try { data.writeString(nonce); reply.transact(3, data, null, IBinder.FLAG_ONEWAY); }
        catch (Exception ignored) {} finally { data.recycle(); }
    }
    private HealthSyncTransport() {}
}
