package io.github.watchlink.healthsync;

import java.io.*;
import java.util.ArrayList;
import java.util.List;

/** Bounded binary IPC. Encoding is independent of host/model ClassLoaders. */
public record SyncBatch(String source, long from, long until, List<SyncRecord> records, List<WorkoutRecord> workouts, List<ScaleRecord> scales) {
    public static final int MAX_RECORDS = 30000;
    public static final int MAX_BYTES = 4 * 1024 * 1024;
    public SyncBatch(String source,long from,long until,List<SyncRecord> records) { this(source,from,until,records,List.of(),List.of()); }
    public SyncBatch(String source,long from,long until,List<SyncRecord> records,List<WorkoutRecord> workouts) { this(source,from,until,records,workouts,List.of()); }
    public SyncBatch {
        if (source == null || !source.matches("[0-9a-f]{64}") || from <= 0 || until <= from
                || until - from > 9L * 86400000 || records == null || records.size() > MAX_RECORDS)
            throw new IllegalArgumentException("INVALID_BATCH");
        if(scales==null||scales.size()>512)throw new IllegalArgumentException("SCALE_LIMIT");
        scales=List.copyOf(scales);
        for(ScaleRecord r:scales)if(r.time()<until-90L*86400000||r.time()>until)throw new IllegalArgumentException("SCALE_OUTSIDE_WINDOW");
        records = List.copyOf(records);
        if(workouts==null || workouts.size()>128)throw new IllegalArgumentException("WORKOUT_LIMIT");
        workouts=List.copyOf(workouts);
        for(WorkoutRecord r:workouts)if(r.start()<until-90L*86400000 || r.end()>until)throw new IllegalArgumentException("WORKOUT_OUTSIDE_WINDOW");
        for (SyncRecord r : records) if (r.start() < from || r.end() > until)
            throw new IllegalArgumentException("OUTSIDE_WINDOW");
    }
    public byte[] encode() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(0x57485333); out.writeUTF(source); out.writeLong(from); out.writeLong(until);
            out.writeInt(records.size());
            for (SyncRecord r : records) {
                out.writeInt(r.kind()); out.writeLong(r.start()); out.writeLong(r.end());
                out.writeLong(r.value()); out.writeLong(r.distance()); out.writeLong(r.calories());
                out.writeInt(r.mode()); out.writeUTF(r.zone());
            }
            out.writeInt(workouts.size());
            for(WorkoutRecord r:workouts) {
                out.writeLong(r.start()); out.writeLong(r.end()); out.writeInt(r.sourceType()); out.writeLong(r.duration());
                out.writeLong(r.distance()); out.writeLong(r.calories()); out.writeInt(r.steps()); out.writeInt(r.averageHeart());
                out.writeInt(r.averagePace()); out.writeInt(r.bestPace()); out.writeUTF(r.zone());
            }
            out.writeInt(scales.size());
            for(ScaleRecord r:scales) {
                out.writeUTF(r.source()); out.writeLong(r.time()); out.writeInt(r.values().size());
                for(var e:new java.util.TreeMap<>(r.values()).entrySet()) {out.writeInt(e.getKey());out.writeDouble(e.getValue());}
            }
        }
        if (bytes.size() > MAX_BYTES) throw new IOException("BATCH_TOO_LARGE");
        return bytes.toByteArray();
    }
    public static SyncBatch decode(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length > MAX_BYTES) throw new IOException("BATCH_TOO_LARGE");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readInt() != 0x57485333) throw new IOException("WIRE_VERSION");
            String source = in.readUTF(); long from = in.readLong(), until = in.readLong();
            int count = in.readInt();
            if (count < 0 || count > MAX_RECORDS) throw new IOException("RECORD_LIMIT");
            List<SyncRecord> rows = new ArrayList<>(count);
            for (int i = 0; i < count; i++) rows.add(new SyncRecord(in.readInt(), in.readLong(), in.readLong(),
                    in.readLong(), in.readLong(), in.readLong(), in.readInt(), in.readUTF()));
            int workoutCount=in.readInt();
            if(workoutCount<0 || workoutCount>128)throw new IOException("WORKOUT_LIMIT");
            List<WorkoutRecord> workouts=new ArrayList<>(workoutCount);
            for(int i=0;i<workoutCount;i++)workouts.add(new WorkoutRecord(in.readLong(),in.readLong(),in.readInt(),in.readLong(),
                    in.readLong(),in.readLong(),in.readInt(),in.readInt(),in.readInt(),in.readInt(),in.readUTF()));
            int scaleCount=in.readInt(); if(scaleCount<0||scaleCount>512)throw new IOException("SCALE_LIMIT");
            List<ScaleRecord> scales=new ArrayList<>(scaleCount);
            for(int i=0;i<scaleCount;i++) {
                String scaleSource=in.readUTF(); long time=in.readLong(); int fields=in.readInt();
                if(fields<1||fields>ScaleRecord.TYPES.size())throw new IOException("SCALE_FIELDS");
                java.util.Map<Integer,Double> values=new java.util.HashMap<>();
                for(int k=0;k<fields;k++)if(values.put(in.readInt(),in.readDouble())!=null)throw new IOException("SCALE_DUPLICATE_FIELD");
                scales.add(new ScaleRecord(scaleSource,time,values));
            }
            if (in.read() != -1) throw new IOException("TRAILING_BYTES");
            return new SyncBatch(source, from, until, rows,workouts,scales);
        } catch (IllegalArgumentException malformed) { throw new IOException("INVALID_BATCH", malformed); }
    }
    @Override public String toString() { return "SyncBatch(records=" + records.size() + ")"; }
}
