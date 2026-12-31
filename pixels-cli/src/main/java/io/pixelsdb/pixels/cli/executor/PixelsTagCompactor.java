/*
 * Copyright 2026 PixelsDB.
 *
 * This file is part of Pixels.
 */
package io.pixelsdb.pixels.cli.executor;

import io.pixelsdb.pixels.common.exception.MainIndexException;
import io.pixelsdb.pixels.common.exception.IndexException;
import io.pixelsdb.pixels.common.exception.MetadataException;
import io.pixelsdb.pixels.common.exception.SinglePointIndexException;
import io.pixelsdb.pixels.common.index.IndexOption;
import io.pixelsdb.pixels.common.index.MainIndex;
import io.pixelsdb.pixels.common.index.SinglePointIndex;
import io.pixelsdb.pixels.common.index.SinglePointIndexFactory;
import io.pixelsdb.pixels.common.index.UpdateBatchRowSetCodec;
import io.pixelsdb.pixels.common.index.service.IndexService;
import io.pixelsdb.pixels.common.metadata.MetadataService;
import io.pixelsdb.pixels.common.physical.Storage;
import io.pixelsdb.pixels.common.utils.ConfigFactory;
import io.pixelsdb.pixels.common.utils.IndexUtils;
import io.pixelsdb.pixels.core.PixelsFooterCache;
import io.pixelsdb.pixels.core.PixelsReader;
import io.pixelsdb.pixels.core.PixelsReaderImpl;
import io.pixelsdb.pixels.core.PixelsWriter;
import io.pixelsdb.pixels.core.PixelsWriterImpl;
import io.pixelsdb.pixels.core.TypeDescription;
import io.pixelsdb.pixels.core.encoding.EncodingLevel;
import io.pixelsdb.pixels.core.reader.PixelsReaderOption;
import io.pixelsdb.pixels.core.reader.PixelsRecordReader;
import io.pixelsdb.pixels.core.utils.PrimaryKeyBytes;
import io.pixelsdb.pixels.core.vector.BinaryColumnVector;
import io.pixelsdb.pixels.core.vector.BooleanColumnVector;
import io.pixelsdb.pixels.core.vector.ByteColumnVector;
import io.pixelsdb.pixels.core.vector.ColumnVector;
import io.pixelsdb.pixels.core.vector.DecimalColumnVector;
import io.pixelsdb.pixels.core.vector.DoubleColumnVector;
import io.pixelsdb.pixels.core.vector.FloatColumnVector;
import io.pixelsdb.pixels.core.vector.IntColumnVector;
import io.pixelsdb.pixels.core.vector.LongDecimalColumnVector;
import io.pixelsdb.pixels.core.vector.LongColumnVector;
import io.pixelsdb.pixels.core.vector.ShortColumnVector;
import io.pixelsdb.pixels.core.vector.VectorizedRowBatch;
import io.pixelsdb.pixels.index.IndexProto;

import com.google.protobuf.ByteString;

import java.io.IOException;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.Deque;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static java.util.Objects.requireNonNull;

/** Rewrites source Pixels rows while applying the durable label tag index. */
final class PixelsTagCompactor
{
    /** Larger batches reduce per-batch vector and primary-key encoding overhead during physical rewrite. */
    private static final int READ_BATCH_SIZE = Math.max(1024,
            Integer.getInteger("pixels.compact.read-batch-size", 4096));
    /** Bound the protobuf and byte-array object graph retained while resolving tag-index keys. */
    private static final int TAG_SPILL_BUFFER_SIZE = 1024 * 1024;
    /** Keep physical rewrite tag updates bounded to one input row batch. */
    private static final int TAG_UPDATE_BLOCK_ROWS = READ_BATCH_SIZE;
    /** Keep source-row resolution requests bounded for wide or composite primary keys. */
    static final int MAX_PRIMARY_RESOLUTION_KEYS_PER_RPC = 16_384;
    /** Experimental opt-in parallelism for independent tag snapshot and source-row resolutions. */
    static final int PRIMARY_RESOLVE_PARALLELISM = Math.max(1, Integer.getInteger(
            "pixels.compact.primary-resolve-parallelism", 1));

    @FunctionalInterface
    interface PrimaryLookup
    {
        long get(IndexProto.IndexKey key, int bucketId) throws SinglePointIndexException;
    }

    private final List<String> sourcePaths;
    private final Storage inputStorage;
    private final Storage outputStorage;
    private final String targetPath;
    private final String tagColumnName;
    private final TagUpdateSpill updateSpill;
    /** Updates grouped by physical file and row group to avoid allocating a Location for every source row. */
    private final Map<Long, Map<Integer, Map<Integer, Map<String, byte[]>>>> updatesByFileAndRowGroup;
    private final Set<String> updateColumnNames;
    private RelocationSpill relocationSpill;
    private final IndexService indexService;
    private final long primaryTableId;
    private final long primaryIndexId;
    private final List<String> primaryKeyColumnNames;
    private final List<TypeDescription> primaryKeyTypes;
    private final MetadataService metadataService;
    private final long blockSize;
    private final short replication;
    private long primaryResolveRowCount;
    private int primaryResolveRpcCount;
    private long primaryResolveNanos;

    /**
     * Immutable snapshot of the durable tag index used by all compaction tasks.
     * Resolving this once is important: the same tag rows are visible to every
     * source-file task, so resolving them in each task multiplies index RPCs by
     * the compaction concurrency.
     */
    static final class TagIndexSnapshot
    {
        /**
         * This grouped structure is built once and shared by every output task.
         * Re-grouping the full tag snapshot in each task multiplied the live
         * map/object graph by the compaction concurrency.
         */
        private final Map<Long, Map<Integer, Map<Integer, Map<String, byte[]>>>> updatesByFileAndRowGroup;
        private final int taggedRowCount;
        private final int tagEntryCount;
        private final int primaryResolveRowCount;
        private final int primaryResolveRpcCount;
        private final long primaryResolveNanos;
        private final TagUpdateSpill updateSpill;

        private TagIndexSnapshot(
                Map<PixelsTagCompactionUpdateMap.Location, Map<String, byte[]>> updates,
                int taggedRowCount,
                int tagEntryCount,
                int primaryResolveRowCount,
                int primaryResolveRpcCount,
                long primaryResolveNanos)
        {
            // Build the physical lookup once.  The source map is intentionally
            // not retained after this conversion; otherwise every compaction
            // task would share the grouped map but the snapshot would still
            // retain a second location-keyed object graph.
            this.updatesByFileAndRowGroup = groupUpdatesByFileAndRowGroup(
                    requireNonNull(updates, "updates is null"));
            this.taggedRowCount = taggedRowCount;
            this.tagEntryCount = tagEntryCount;
            this.primaryResolveRowCount = primaryResolveRowCount;
            this.primaryResolveRpcCount = primaryResolveRpcCount;
            this.primaryResolveNanos = primaryResolveNanos;
            this.updateSpill = null;
        }

        private TagIndexSnapshot(
                Map<Long, Map<Integer, Map<Integer, Map<String, byte[]>>>> groupedUpdates,
                int taggedRowCount,
                int tagEntryCount,
                int primaryResolveRowCount,
                int primaryResolveRpcCount,
                long primaryResolveNanos,
                boolean alreadyGrouped)
        {
            this.updatesByFileAndRowGroup = requireNonNull(groupedUpdates, "groupedUpdates is null");
            this.taggedRowCount = taggedRowCount;
            this.tagEntryCount = tagEntryCount;
            this.primaryResolveRowCount = primaryResolveRowCount;
            this.primaryResolveRpcCount = primaryResolveRpcCount;
            this.primaryResolveNanos = primaryResolveNanos;
            this.updateSpill = null;
        }

        private TagIndexSnapshot(
                TagUpdateSpill updateSpill,
                int taggedRowCount,
                int tagEntryCount,
                int primaryResolveRowCount,
                int primaryResolveRpcCount,
                long primaryResolveNanos)
        {
            this.updatesByFileAndRowGroup = java.util.Collections.emptyMap();
            this.taggedRowCount = taggedRowCount;
            this.tagEntryCount = tagEntryCount;
            this.primaryResolveRowCount = primaryResolveRowCount;
            this.primaryResolveRpcCount = primaryResolveRpcCount;
            this.primaryResolveNanos = primaryResolveNanos;
            this.updateSpill = requireNonNull(updateSpill, "updateSpill is null");
        }

        Map<Long, Map<Integer, Map<Integer, Map<String, byte[]>>>> getUpdatesByFileAndRowGroup()
        {
            return updatesByFileAndRowGroup;
        }

        int getUpdateLocationCount()
        {
            if (updateSpill != null)
            {
                return taggedRowCount;
            }
            int count = 0;
            for (Map<Integer, Map<Integer, Map<String, byte[]>>> rowGroups :
                    updatesByFileAndRowGroup.values())
            {
                for (Map<Integer, Map<String, byte[]>> rows : rowGroups.values())
                {
                    count += rows.size();
                }
            }
            return count;
        }

        int getTaggedRowCount()
        {
            return taggedRowCount;
        }

        int getTagEntryCount()
        {
            return tagEntryCount;
        }

        int getPrimaryResolveRowCount()
        {
            return primaryResolveRowCount;
        }

        int getPrimaryResolveRpcCount()
        {
            return primaryResolveRpcCount;
        }

        long getPrimaryResolveNanos()
        {
            return primaryResolveNanos;
        }

        TagUpdateSpill getUpdateSpill()
        {
            return updateSpill;
        }

        void cleanup()
        {
            if (updateSpill != null)
            {
                updateSpill.cleanup();
            }
        }
    }

    /**
     * Disk-backed relocation records for one physical compact output.
     * Keeping the source row id, resolved primary key, and output row location
     * in a sequential spill avoids retaining millions of protobuf/map objects
     * until metadata publication.
     */
    static final class RelocationSpill
    {
        @FunctionalInterface
        interface Consumer
        {
            void accept(long rowId, IndexProto.IndexKey primaryKey, IndexProto.RowLocation location)
                    throws IOException, IndexException, MetadataException;
        }

        private static final int BUFFER_SIZE = 1024 * 1024;
        private final Path path;
        private DataOutputStream output;
        private long recordCount;

        private RelocationSpill() throws IOException
        {
            this.path = Files.createTempFile("pixels-compact-relocation-", ".bin");
            this.output = new DataOutputStream(new BufferedOutputStream(
                    Files.newOutputStream(path), BUFFER_SIZE));
        }

        static RelocationSpill create() throws IOException
        {
            return new RelocationSpill();
        }

        void append(long rowId, IndexProto.IndexKey primaryKey, IndexProto.RowLocation location)
                throws IOException
        {
            requireNonNull(primaryKey, "primaryKey is null");
            requireNonNull(location, "location is null");
            if (output == null)
            {
                throw new IOException("relocation spill is already closed");
            }
            byte[] keyBytes = primaryKey.toByteArray();
            output.writeInt(keyBytes.length);
            output.write(keyBytes);
            output.writeLong(rowId);
            output.writeInt(location.getRgId());
            output.writeInt(location.getRgRowOffset());
            recordCount++;
        }

        long size()
        {
            return recordCount;
        }

        boolean isEmpty()
        {
            return recordCount == 0;
        }

        void finish() throws IOException
        {
            if (output != null)
            {
                output.flush();
                output.close();
                output = null;
            }
        }

        void forEach(Consumer consumer) throws IOException, IndexException, MetadataException
        {
            requireNonNull(consumer, "consumer is null");
            finish();
            try (DataInputStream input = new DataInputStream(new BufferedInputStream(
                    Files.newInputStream(path), BUFFER_SIZE)))
            {
                while (true)
                {
                    final int keyLength;
                    try
                    {
                        keyLength = input.readInt();
                    }
                    catch (java.io.EOFException endOfFile)
                    {
                        break;
                    }
                    if (keyLength <= 0)
                    {
                        throw new IOException("invalid relocation primary-key length: " + keyLength);
                    }
                    byte[] keyBytes = input.readNBytes(keyLength);
                    if (keyBytes.length != keyLength)
                    {
                        throw new IOException("truncated relocation primary-key record");
                    }
                    long rowId = input.readLong();
                    int rowGroupId = input.readInt();
                    int rowOffset = input.readInt();
                    consumer.accept(rowId, IndexProto.IndexKey.parseFrom(keyBytes),
                            IndexProto.RowLocation.newBuilder()
                                    .setRgId(rowGroupId)
                                    .setRgRowOffset(rowOffset)
                                    .build());
                }
            }
        }

        void cleanup()
        {
            try
            {
                if (output != null)
                {
                    output.close();
                    output = null;
                }
            }
            catch (IOException ignored)
            {
                // Best effort cleanup after a failed compaction.
            }
            try
            {
                Files.deleteIfExists(path);
            }
            catch (IOException e)
            {
                System.err.println("failed to delete relocation spill: " + path);
            }
        }
    }

    /** Disk-backed tag updates partitioned by source file and row group. */
    static final class TagUpdateSpill
    {
        private static final int BUFFER_SIZE = 1024 * 1024;
        private static final int MAX_OPEN_OUTPUTS = 32;
        private final Path directory;
        private final LinkedHashMap<String, DataOutputStream> outputs = new LinkedHashMap<>(
                64, 0.75f, true);
        private final Set<String> updateColumnNames = new HashSet<>();
        /**
         * Values belonging to one durable UpdateBatch are constant for every
         * row in that batch.  Keep that small batch-level dictionary in memory
         * and let the row spill contain only a reference to it.  This avoids
         * writing the same column names and tag bytes once per row.
         */
        private final Map<Long, Map<String, byte[]>> valueSets = new HashMap<>();
        private long nextValueSetId = 1L;

        private TagUpdateSpill() throws IOException
        {
            directory = Files.createTempDirectory("pixels-tag-updates-");
        }

        static TagUpdateSpill create() throws IOException
        {
            return new TagUpdateSpill();
        }

        private static String groupName(long fileId, int rowGroupId, int blockId)
        {
            return "f" + fileId + "-r" + rowGroupId + "-b" + blockId + ".bin";
        }

        private DataOutputStream outputFor(long fileId, int rowGroupId, int blockId) throws IOException
        {
            String name = groupName(fileId, rowGroupId, blockId);
            DataOutputStream output = outputs.get(name);
            if (output != null)
            {
                return output;
            }
            if (outputs.size() >= MAX_OPEN_OUTPUTS)
            {
                String eldest = outputs.keySet().iterator().next();
                DataOutputStream evicted = outputs.remove(eldest);
                evicted.flush();
                evicted.close();
            }
            output = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(
                    directory.resolve(name), StandardOpenOption.CREATE, StandardOpenOption.APPEND),
                    BUFFER_SIZE));
            outputs.put(name, output);
            return output;
        }

        void append(long fileId, int rowGroupId, int rowOffset, String columnName, byte[] tag)
                throws IOException
        {
            updateColumnNames.add(columnName);
            int blockId = rowOffset / TAG_UPDATE_BLOCK_ROWS;
            DataOutputStream output = outputFor(fileId, rowGroupId, blockId);
            output.writeInt(rowOffset);
            output.writeUTF(columnName);
            output.writeInt(tag.length);
            output.write(tag);
        }

        long registerValueSet(List<IndexProto.UpdateBatchValue> values)
        {
            Map<String, byte[]> valueSet = new LinkedHashMap<>();
            for (IndexProto.UpdateBatchValue value : values)
            {
                if (value.getColumnName().isEmpty())
                {
                    continue;
                }
                updateColumnNames.add(value.getColumnName());
                valueSet.put(value.getColumnName(), value.getTag().toByteArray());
            }
            if (valueSet.isEmpty())
            {
                throw new IllegalArgumentException("cannot register an empty UpdateBatch value set");
            }
            long valueSetId = nextValueSetId++;
            valueSets.put(valueSetId, valueSet);
            return valueSetId;
        }

        /**
         * Append one physical row's reference to a batch-level value set.
         * The -1 marker is impossible for a physical row offset and allows
         * load() to remain backward-compatible with the original per-column
         * spill records produced by append().
         */
        void appendValueSet(long fileId, int rowGroupId, int rowOffset, long valueSetId)
                throws IOException
        {
            if (!valueSets.containsKey(valueSetId))
            {
                throw new IOException("unknown UpdateBatch value set: " + valueSetId);
            }
            int blockId = rowOffset / TAG_UPDATE_BLOCK_ROWS;
            DataOutputStream output = outputFor(fileId, rowGroupId, blockId);
            output.writeInt(-1);
            output.writeInt(rowOffset);
            output.writeLong(valueSetId);
        }

        Set<String> getUpdateColumnNames()
        {
            return Set.copyOf(updateColumnNames);
        }

        /**
         * Load and remove one physical input batch. Loading an entire row group
         * recreates the large object graph this spill is intended to avoid: a
         * 10M-row row group contains hundreds of millions of tag records.
         */
        Map<Integer, Map<String, byte[]>> load(long fileId, int rowGroupId, int blockId)
                throws IOException
        {
            String name = groupName(fileId, rowGroupId, blockId);
            DataOutputStream output = outputs.remove(name);
            if (output != null)
            {
                output.flush();
                output.close();
            }
            Path path = directory.resolve(name);
            if (!Files.exists(path))
            {
                return java.util.Collections.emptyMap();
            }
            Map<Integer, Map<String, byte[]>> updates = new HashMap<>();
            try (DataInputStream input = new DataInputStream(new BufferedInputStream(
                    Files.newInputStream(path), BUFFER_SIZE)))
            {
                while (true)
                {
                    int rowOffset;
                    try
                    {
                        rowOffset = input.readInt();
                    }
                    catch (java.io.EOFException endOfFile)
                    {
                        break;
                    }
                    if (rowOffset == -1)
                    {
                        rowOffset = input.readInt();
                        long valueSetId = input.readLong();
                        Map<String, byte[]> valueSet = valueSets.get(valueSetId);
                        if (valueSet == null)
                        {
                            throw new IOException("unknown UpdateBatch value set: " + valueSetId);
                        }
                        Map<String, byte[]> columns = updates.computeIfAbsent(rowOffset,
                                ignored -> new LinkedHashMap<>());
                        columns.putAll(valueSet);
                        continue;
                    }
                    String columnName = input.readUTF();
                    int tagLength = input.readInt();
                    if (tagLength < 0)
                    {
                        throw new IOException("negative tag update length");
                    }
                    byte[] tag = input.readNBytes(tagLength);
                    if (tag.length != tagLength)
                    {
                        throw new IOException("truncated tag update record");
                    }
                    Map<String, byte[]> columns = updates.computeIfAbsent(rowOffset,
                            ignored -> new LinkedHashMap<>());
                    // UpdateBatch records are replayed in strictly increasing
                    // batch-id order.  Multiple batches may therefore target
                    // the same physical row after a relocation; the later
                    // batch is the visible value and must replace the older
                    // value rather than making COMPACT fail.
                    columns.put(columnName, tag);
                }
            }
            Files.deleteIfExists(path);
            return updates;
        }

        void finish() throws IOException
        {
            for (DataOutputStream output : outputs.values())
            {
                output.flush();
                output.close();
            }
            outputs.clear();
        }

        void cleanup()
        {
            try
            {
                finish();
                if (Files.exists(directory))
                {
                    try (java.nio.file.DirectoryStream<Path> entries = Files.newDirectoryStream(directory))
                    {
                        for (Path entry : entries)
                        {
                            Files.deleteIfExists(entry);
                        }
                    }
                    Files.deleteIfExists(directory);
                }
                valueSets.clear();
            }
            catch (IOException e)
            {
                System.err.println("failed to delete tag update spill: " + directory);
            }
        }
    }

    private PixelsTagCompactor(
            List<String> sourcePaths,
            Storage inputStorage,
            Storage outputStorage,
            String targetPath,
            String tagColumnName,
            Map<Long, Map<Integer, Map<Integer, Map<String, byte[]>>>> updatesByFileAndRowGroup,
            TagUpdateSpill updateSpill,
            Map<Long, IndexProto.IndexKey> primaryKeysByRowId,
            IndexService indexService,
            long primaryTableId,
            long primaryIndexId,
            List<String> primaryKeyColumnNames,
            List<TypeDescription> primaryKeyTypes,
            MetadataService metadataService,
            long blockSize,
            short replication)
    {
        this.sourcePaths = List.copyOf(requireNonNull(sourcePaths, "sourcePaths is null"));
        this.inputStorage = requireNonNull(inputStorage, "inputStorage is null");
        this.outputStorage = requireNonNull(outputStorage, "outputStorage is null");
        this.targetPath = requireNonNull(targetPath, "targetPath is null");
        this.tagColumnName = requireNonNull(tagColumnName, "tagColumnName is null");
        this.updateSpill = updateSpill;
        // The snapshot owns the grouped update map and shares it across output
        // tasks.  Do not regroup it here: that creates one full duplicate per
        // compaction task and is a dominant source of heap pressure.
        this.updatesByFileAndRowGroup = requireNonNull(
                updatesByFileAndRowGroup, "updatesByFileAndRowGroup is null");
        this.updateColumnNames = updateSpill == null ?
                collectUpdateColumnNames(this.updatesByFileAndRowGroup) : updateSpill.getUpdateColumnNames();
        // The legacy map argument is retained for the unit-test construction
        // path. Physical compaction writes source-row relocation records to a
        // disk spill instead of retaining one key and one location object per
        // source row in the Java heap.
        requireNonNull(primaryKeysByRowId, "primaryKeysByRowId is null");
        this.indexService = requireNonNull(indexService, "indexService is null");
        this.primaryTableId = primaryTableId;
        this.primaryIndexId = primaryIndexId;
        this.primaryKeyColumnNames = List.copyOf(requireNonNull(primaryKeyColumnNames,
                "primaryKeyColumnNames is null"));
        this.primaryKeyTypes = List.copyOf(requireNonNull(primaryKeyTypes,
                "primaryKeyTypes is null"));
        if (this.primaryKeyColumnNames.isEmpty() ||
                this.primaryKeyColumnNames.size() != this.primaryKeyTypes.size())
        {
            throw new IllegalArgumentException("primary-key column names and types must have the same non-zero size");
        }
        this.metadataService = requireNonNull(metadataService, "metadataService is null");
        this.blockSize = blockSize;
        this.replication = replication;
    }

    private static Map<Long, Map<Integer, Map<Integer, Map<String, byte[]>>>> groupUpdatesByFileAndRowGroup(
            Map<PixelsTagCompactionUpdateMap.Location, Map<String, byte[]>> updates)
    {
        Map<Long, Map<Integer, Map<Integer, Map<String, byte[]>>>> grouped = new HashMap<>();
        for (Map.Entry<PixelsTagCompactionUpdateMap.Location, Map<String, byte[]>> entry : updates.entrySet())
        {
            PixelsTagCompactionUpdateMap.Location location = entry.getKey();
            grouped.computeIfAbsent(location.fileId(), ignored -> new HashMap<>())
                    .computeIfAbsent(location.rowGroupId(), ignored -> new HashMap<>())
                    .put(location.rowOffset(), entry.getValue());
        }
        return grouped;
    }

    private static Set<String> collectUpdateColumnNames(
            Map<Long, Map<Integer, Map<Integer, Map<String, byte[]>>>> grouped)
    {
        Set<String> columnNames = new HashSet<>();
        for (Map<Integer, Map<Integer, Map<String, byte[]>>> rowGroups : grouped.values())
        {
            for (Map<Integer, Map<String, byte[]>> rows : rowGroups.values())
            {
                for (Map<String, byte[]> columns : rows.values())
                {
                    columnNames.addAll(columns.keySet());
                }
            }
        }
        return columnNames;
    }

    static PixelsTagCompactor create(
            List<String> sourcePaths,
            Storage inputStorage,
            Storage outputStorage,
            String targetPath,
            String tagColumnName,
            List<IndexProto.TagIndexEntry> tagEntries,
            long primaryTableId,
            long primaryIndexId,
            IndexService indexService,
            List<String> primaryKeyColumnNames,
            List<TypeDescription> primaryKeyTypes,
            MetadataService metadataService,
            long blockSize,
            short replication)
            throws IndexException, MainIndexException
    {
        TagIndexSnapshot snapshot = prepareTagIndexSnapshot(
                tagEntries, primaryTableId, primaryIndexId, indexService);
        return create(sourcePaths, inputStorage, outputStorage, targetPath, tagColumnName,
                snapshot, primaryTableId, primaryIndexId, indexService, primaryKeyColumnNames,
                primaryKeyTypes, metadataService, blockSize, replication);
    }

    static PixelsTagCompactor create(
            List<String> sourcePaths,
            Storage inputStorage,
            Storage outputStorage,
            String targetPath,
            String tagColumnName,
            TagIndexSnapshot snapshot,
            long primaryTableId,
            long primaryIndexId,
            IndexService indexService,
            List<String> primaryKeyColumnNames,
            List<TypeDescription> primaryKeyTypes,
            MetadataService metadataService,
            long blockSize,
            short replication)
            throws MainIndexException
    {
        requireNonNull(snapshot, "snapshot is null");
        requireNonNull(indexService, "indexService is null");
        requireNonNull(metadataService, "metadataService is null");
        return new PixelsTagCompactor(
                sourcePaths, inputStorage, outputStorage, targetPath, tagColumnName,
                snapshot.getUpdatesByFileAndRowGroup(), snapshot.getUpdateSpill(),
                java.util.Collections.emptyMap(), indexService,
                primaryTableId, primaryIndexId,
                primaryKeyColumnNames, primaryKeyTypes, metadataService, blockSize, replication);
    }

    /**
     * Build the COMPACT update view directly from V2 row-set batches.
     * Stable row ids are resolved in bounded chunks; no global primary-key
     * map or key-ordinal array is retained.
     *
     * @return a V2 snapshot, or {@code null} when no V2 batch exists.
     */
    static TagIndexSnapshot prepareUpdateBatchSnapshot(
            IndexService indexService,
            long primaryTableId,
            long primaryIndexId,
            List<String> configuredTagColumns)
            throws IndexException
    {
        requireNonNull(indexService, "indexService is null");
        requireNonNull(configuredTagColumns, "configuredTagColumns is null");

        Set<String> configuredColumns = new HashSet<>();
        for (String column : configuredTagColumns)
        {
            if (column != null && !column.isBlank())
            {
                configuredColumns.add(column.toLowerCase(java.util.Locale.ROOT));
            }
        }

        TagUpdateSpill updateSpill = null;
        int[] batchCount = {0};
        int[] taggedRowCount = {0};
        int[] tagEntryCount = {0};
        long[] lastBatchId = {0L};
        try
        {
            updateSpill = TagUpdateSpill.create();
            TagUpdateSpill spill = updateSpill;
            indexService.forEachUpdateBatch(primaryTableId, primaryIndexId, batch -> {
                if (batch.getTableId() != primaryTableId || batch.getIndexId() != primaryIndexId ||
                        batch.getBatchId() == 0 || batch.getBatchId() <= lastBatchId[0] ||
                        !batch.hasRowSet())
                {
                    throw new IndexException("invalid or out-of-order persisted UpdateBatch");
                }
                lastBatchId[0] = batch.getBatchId();

                List<IndexProto.UpdateBatchValue> values = batch.getValuesList().stream()
                        .filter(value -> !value.getColumnName().isEmpty() &&
                                (configuredColumns.isEmpty() || configuredColumns.contains(
                                        value.getColumnName().toLowerCase(java.util.Locale.ROOT))))
                        .collect(java.util.stream.Collectors.toList());
                batchCount[0]++;
                if (values.isEmpty())
                {
                    return;
                }

                List<Long> rowIds = UpdateBatchRowSetCodec.decode(batch.getRowSet());
                if (rowIds.size() > Integer.MAX_VALUE - taggedRowCount[0] ||
                        values.size() > Integer.MAX_VALUE - tagEntryCount[0])
                {
                    throw new IndexException("UpdateBatch snapshot counters overflow");
                }
                taggedRowCount[0] += rowIds.size();
                tagEntryCount[0] += values.size();
                long valueSetId = spill.registerValueSet(values);

                for (int offset = 0; offset < rowIds.size(); offset += MAX_PRIMARY_RESOLUTION_KEYS_PER_RPC)
                {
                    int end = Math.min(rowIds.size(), offset + MAX_PRIMARY_RESOLUTION_KEYS_PER_RPC);
                    List<Long> rowIdChunk = rowIds.subList(offset, end);
                    List<IndexProto.RowIdLocation> locations = indexService.resolveRowLocations(
                            primaryTableId, rowIdChunk);
                    if (locations.size() != rowIdChunk.size())
                    {
                        throw new IndexException("row-location response size does not match UpdateBatch row set");
                    }
                    for (int i = 0; i < locations.size(); i++)
                    {
                        IndexProto.RowIdLocation location = locations.get(i);
                        if (location.getRowId() != rowIdChunk.get(i) || !location.hasRowLocation())
                        {
                            throw new IndexException("row-location response is not aligned with UpdateBatch row set");
                        }
                        IndexProto.RowLocation physical = location.getRowLocation();
                        try
                        {
                            // The batch values are registered once above;
                            // append one compact row reference instead of
                            // repeating all 60 column names and tag bytes.
                            spill.appendValueSet(physical.getFileId(), physical.getRgId(),
                                    physical.getRgRowOffset(), valueSetId);
                        }
                        catch (IOException e)
                        {
                            throw new IndexException("failed to spill UpdateBatch row reference", e);
                        }
                    }
                }
            });
            if (batchCount[0] == 0)
            {
                updateSpill.cleanup();
                return null;
            }
            updateSpill.finish();
            TagIndexSnapshot snapshot = new TagIndexSnapshot(updateSpill,
                    taggedRowCount[0], tagEntryCount[0], taggedRowCount[0], 0, 0L);
            updateSpill = null;
            return snapshot;
        }
        catch (IOException e)
        {
            throw new IndexException("failed to build UpdateBatch COMPACT snapshot", e);
        }
        finally
        {
            if (updateSpill != null)
            {
                updateSpill.cleanup();
            }
        }
    }

    static TagIndexSnapshot prepareTagIndexSnapshot(
            List<IndexProto.TagIndexEntry> tagEntries,
            long primaryTableId,
            long primaryIndexId,
            IndexService indexService)
            throws IndexException
    {
        requireNonNull(tagEntries, "tagEntries is null");
        requireNonNull(indexService, "indexService is null");

        Map<ByteBuffer, Long> primaryKeyRowIds = new HashMap<>();
        Map<Long, IndexProto.IndexKey> primaryKeysByRowId = new HashMap<>();
        Map<Long, PixelsTagCompactionUpdateMap.Location> rowLocations = new HashMap<>();
        Set<ByteBuffer> distinctPrimaryKeys = new HashSet<>();
        List<IndexProto.IndexKey> pendingKeys = new ArrayList<>(MAX_PRIMARY_RESOLUTION_KEYS_PER_RPC);
        List<List<IndexProto.IndexKey>> batches = new ArrayList<>();

        for (IndexProto.TagIndexEntry entry : tagEntries)
        {
            for (ByteString encodedPrimaryKey : entry.getPrimaryKeysList())
            {
                ByteBuffer primaryKey = ByteBuffer.wrap(encodedPrimaryKey.toByteArray());
                if (distinctPrimaryKeys.add(primaryKey))
                {
                    pendingKeys.add(IndexProto.IndexKey.newBuilder()
                            .setTableId(primaryTableId)
                            .setIndexId(primaryIndexId)
                            .setKey(encodedPrimaryKey)
                            .setTimestamp(Long.MAX_VALUE)
                            .build());
                }
                if (pendingKeys.size() >= MAX_PRIMARY_RESOLUTION_KEYS_PER_RPC)
                {
                    batches.add(List.copyOf(pendingKeys));
                    pendingKeys.clear();
                }
            }
        }
        if (!pendingKeys.isEmpty())
        {
            batches.add(List.copyOf(pendingKeys));
        }

        int resolveRpcCount = batches.size();
        int resolvedRowCount = 0;
        long resolveStart = System.nanoTime();
        int workerCount = Math.min(PRIMARY_RESOLVE_PARALLELISM, batches.size());
        if (workerCount <= 1)
        {
            for (List<IndexProto.IndexKey> batch : batches)
            {
                resolvedRowCount += recordTagRows(batch,
                        resolvePrimaryBatch(indexService, primaryTableId, primaryIndexId, batch),
                        primaryKeyRowIds, primaryKeysByRowId, rowLocations);
            }
        }
        else
        {
            ExecutorService executor = Executors.newFixedThreadPool(workerCount);
            try
            {
                List<Future<List<IndexProto.ResolvePrimaryEntry>>> futures = new ArrayList<>(batches.size());
                for (List<IndexProto.IndexKey> batch : batches)
                {
                    futures.add(executor.submit(() -> resolvePrimaryBatch(
                            indexService, primaryTableId, primaryIndexId, batch)));
                }
                for (int i = 0; i < futures.size(); i++)
                {
                    try
                    {
                        resolvedRowCount += recordTagRows(batches.get(i), futures.get(i).get(),
                                primaryKeyRowIds, primaryKeysByRowId, rowLocations);
                    }
                    catch (InterruptedException e)
                    {
                        Thread.currentThread().interrupt();
                        throw new IndexException("interrupted while resolving tag snapshot primary keys", e);
                    }
                    catch (ExecutionException e)
                    {
                        Throwable cause = e.getCause();
                        if (cause instanceof IndexException)
                        {
                            throw (IndexException) cause;
                        }
                        throw new IndexException("failed to resolve tag snapshot primary keys", cause);
                    }
                }
            }
            finally
            {
                executor.shutdownNow();
            }
        }
        long resolveNanos = System.nanoTime() - resolveStart;
        if (primaryKeyRowIds.size() != distinctPrimaryKeys.size())
        {
            throw new IllegalArgumentException("tag index primary key has no primary-index row id");
        }

        List<PixelsTagCompactionUpdateMap.Entry> entries = new ArrayList<>(tagEntries.size());
        for (IndexProto.TagIndexEntry entry : tagEntries)
        {
            List<byte[]> encodedRowIds = new ArrayList<>(entry.getPrimaryKeysCount());
            for (ByteString encodedPrimaryKey : entry.getPrimaryKeysList())
            {
                Long rowId = primaryKeyRowIds.get(ByteBuffer.wrap(encodedPrimaryKey.toByteArray()));
                if (rowId == null)
                {
                    throw new IllegalArgumentException("tag index primary key resolution disappeared");
                }
                encodedRowIds.add(ByteBuffer.allocate(Long.BYTES).putLong(rowId).array());
            }
            entries.add(new PixelsTagCompactionUpdateMap.Entry(
                    entry.getColumnName(), entry.getTag().toByteArray(), encodedRowIds));
        }
        Map<PixelsTagCompactionUpdateMap.Location, Map<String, byte[]>> updates =
                PixelsTagCompactionUpdateMap.build(entries, rowLocations);
        return new TagIndexSnapshot(updates, primaryKeyRowIds.size(), tagEntries.size(),
                resolvedRowCount, resolveRpcCount, resolveNanos);
    }

    /**
     * Build the tag snapshot without retaining the complete streamed protobuf
     * entries.  The entry payload is spilled as column/tag plus integer key
     * ordinals; the unique primary-key bytes are spilled once and resolved in
     * bounded RPC batches.  This is deliberately separate from the list-based
     * helper above so the small existing unit-test path remains unchanged.
     */
    static TagIndexSnapshot prepareTagIndexSnapshot(
            IndexService indexService,
            long primaryTableId,
            long primaryIndexId,
            List<String> configuredTagColumns)
            throws IndexException
    {
        requireNonNull(indexService, "indexService is null");
        requireNonNull(configuredTagColumns, "configuredTagColumns is null");

        Path entrySpill = null;
        Path keySpill = null;
        TagUpdateSpill updateSpill = null;
        Map<ByteBuffer, Integer> keyOrdinals = new HashMap<>();
        Set<String> logicalTagEntries = new HashSet<>();
        try
        {
            entrySpill = Files.createTempFile("pixels-tag-entries-", ".bin");
            keySpill = Files.createTempFile("pixels-tag-keys-", ".bin");
            try (DataOutputStream entryOutput = new DataOutputStream(new BufferedOutputStream(
                    Files.newOutputStream(entrySpill), TAG_SPILL_BUFFER_SIZE));
                 DataOutputStream keyOutput = new DataOutputStream(new BufferedOutputStream(
                         Files.newOutputStream(keySpill), TAG_SPILL_BUFFER_SIZE)))
            {
                indexService.forEachTagIndexEntry(primaryTableId, primaryIndexId, entry -> {
                    if (!entry.getColumnName().isEmpty() && configuredTagColumns.stream().noneMatch(
                            name -> name.equalsIgnoreCase(entry.getColumnName())))
                    {
                        return;
                    }
                    try
                    {
                        logicalTagEntries.add(entry.getColumnName() + "\u0000" +
                                Arrays.toString(entry.getTag().toByteArray()));
                        entryOutput.writeUTF(entry.getColumnName());
                        byte[] tag = entry.getTag().toByteArray();
                        entryOutput.writeInt(tag.length);
                        entryOutput.write(tag);
                        entryOutput.writeInt(entry.getPrimaryKeysCount());
                        for (ByteString encodedPrimaryKey : entry.getPrimaryKeysList())
                        {
                            byte[] keyBytes = encodedPrimaryKey.toByteArray();
                            ByteBuffer key = ByteBuffer.wrap(keyBytes);
                            Integer ordinal = keyOrdinals.get(key);
                            if (ordinal == null)
                            {
                                ordinal = keyOrdinals.size();
                                keyOrdinals.put(key, ordinal);
                                keyOutput.writeInt(keyBytes.length);
                                keyOutput.write(keyBytes);
                            }
                            entryOutput.writeInt(ordinal);
                        }
                    }
                    catch (IOException e)
                    {
                        throw new IndexException("failed to spill streamed tag index entry", e);
                    }
                });
                entryOutput.flush();
                keyOutput.flush();
            }

            int keyCount = keyOrdinals.size();
            keyOrdinals.clear();
            long[] fileIds = new long[keyCount];
            int[] rowGroupIds = new int[keyCount];
            int[] rowOffsets = new int[keyCount];
            int resolveRpcCount = 0;
            int resolvedRowCount = 0;
            long resolveStart = System.nanoTime();
            try (DataInputStream keyInput = new DataInputStream(new BufferedInputStream(
                    Files.newInputStream(keySpill), TAG_SPILL_BUFFER_SIZE)))
            {
                int ordinal = 0;
                while (ordinal < keyCount)
                {
                    List<IndexProto.IndexKey> batch = new ArrayList<>(MAX_PRIMARY_RESOLUTION_KEYS_PER_RPC);
                    while (ordinal + batch.size() < keyCount && batch.size() < MAX_PRIMARY_RESOLUTION_KEYS_PER_RPC)
                    {
                        int keyLength = keyInput.readInt();
                        if (keyLength < 0)
                        {
                            throw new IllegalArgumentException("negative spilled primary-key length");
                        }
                        byte[] keyBytes = keyInput.readNBytes(keyLength);
                        if (keyBytes.length != keyLength)
                        {
                            throw new IOException("truncated spilled primary-key record");
                        }
                        batch.add(IndexProto.IndexKey.newBuilder()
                                .setTableId(primaryTableId)
                                .setIndexId(primaryIndexId)
                                .setKey(ByteString.copyFrom(keyBytes))
                                .setTimestamp(Long.MAX_VALUE)
                                .build());
                    }
                    List<IndexProto.ResolvePrimaryEntry> resolved =
                            resolvePrimaryBatch(indexService, primaryTableId, primaryIndexId, batch);
                    if (resolved.size() != batch.size())
                    {
                        throw new IllegalArgumentException("primary resolve response size does not match spilled tag keys");
                    }
                    for (int i = 0; i < resolved.size(); i++)
                    {
                        IndexProto.ResolvePrimaryEntry row = resolved.get(i);
                        if (row.getRowId() < 0 || !row.hasIndexKey() || !row.hasRowLocation() ||
                                !row.getIndexKey().getKey().equals(batch.get(i).getKey()))
                        {
                            throw new IllegalArgumentException("primary resolve response does not match spilled tag key");
                        }
                        IndexProto.RowLocation location = row.getRowLocation();
                        fileIds[ordinal + i] = location.getFileId();
                        rowGroupIds[ordinal + i] = location.getRgId();
                        rowOffsets[ordinal + i] = location.getRgRowOffset();
                    }
                    ordinal += batch.size();
                    resolvedRowCount += resolved.size();
                    resolveRpcCount++;
                }
            }
            long resolveNanos = System.nanoTime() - resolveStart;

            updateSpill = TagUpdateSpill.create();
            try (DataInputStream entryInput = new DataInputStream(new BufferedInputStream(
                    Files.newInputStream(entrySpill), TAG_SPILL_BUFFER_SIZE)))
            {
                while (true)
                {
                    String columnName;
                    try
                    {
                        columnName = entryInput.readUTF();
                    }
                    catch (java.io.EOFException endOfFile)
                    {
                        break;
                    }
                    int tagLength = entryInput.readInt();
                    if (tagLength < 0)
                    {
                        throw new IllegalArgumentException("negative spilled tag length");
                    }
                    byte[] tag = entryInput.readNBytes(tagLength);
                    if (tag.length != tagLength)
                    {
                        throw new IOException("truncated spilled tag record");
                    }
                    int primaryKeyCount = entryInput.readInt();
                    if (primaryKeyCount < 0)
                    {
                        throw new IllegalArgumentException("negative spilled tag primary-key count");
                    }
                    for (int i = 0; i < primaryKeyCount; i++)
                    {
                        int ordinal = entryInput.readInt();
                        if (ordinal < 0 || ordinal >= keyCount)
                        {
                            throw new IllegalArgumentException("spilled tag key ordinal is out of range: " + ordinal);
                        }
                        updateSpill.append(fileIds[ordinal], rowGroupIds[ordinal], rowOffsets[ordinal],
                                columnName, tag);
                    }
                }
            }
            updateSpill.finish();
            TagIndexSnapshot snapshot = new TagIndexSnapshot(updateSpill, keyCount,
                    logicalTagEntries.size(), resolvedRowCount, resolveRpcCount, resolveNanos);
            updateSpill = null;
            return snapshot;
        }
        catch (IOException e)
        {
            throw new IndexException("failed to build streamed tag index snapshot", e);
        }
        finally
        {
            keyOrdinals.clear();
            logicalTagEntries.clear();
            if (entrySpill != null)
            {
                try
                {
                    Files.deleteIfExists(entrySpill);
                }
                catch (IOException ignored)
                {
                    System.err.println("failed to delete tag entry spill: " + entrySpill);
                }
            }
            if (keySpill != null)
            {
                try
                {
                    Files.deleteIfExists(keySpill);
                }
                catch (IOException ignored)
                {
                    System.err.println("failed to delete tag key spill: " + keySpill);
                }
            }
            if (updateSpill != null)
            {
                updateSpill.cleanup();
            }
        }
    }

    private static List<IndexProto.ResolvePrimaryEntry> resolvePrimaryBatch(
            IndexService indexService,
            long primaryTableId,
            long primaryIndexId,
            List<IndexProto.IndexKey> batch)
            throws IndexException
    {
        return indexService.resolvePrimaryEntries(primaryTableId, primaryIndexId, batch);
    }

    private static int recordTagRows(
            List<IndexProto.IndexKey> requestedKeys,
            List<IndexProto.ResolvePrimaryEntry> resolvedEntries,
            Map<ByteBuffer, Long> primaryKeyRowIds,
            Map<Long, IndexProto.IndexKey> primaryKeysByRowId,
            Map<Long, PixelsTagCompactionUpdateMap.Location> rowLocations)
    {
        if (resolvedEntries.size() != requestedKeys.size())
        {
            throw new IllegalArgumentException("primary resolve response size does not match tag index request");
        }
        for (int i = 0; i < resolvedEntries.size(); i++)
        {
            IndexProto.ResolvePrimaryEntry resolved = resolvedEntries.get(i);
            if (resolved.getRowId() < 0 || !resolved.hasIndexKey() || !resolved.hasRowLocation())
            {
                throw new IllegalArgumentException("tag index primary resolve response contains an invalid row");
            }
            IndexProto.IndexKey requestedKey = requestedKeys.get(i);
            if (!requestedKey.getKey().equals(resolved.getIndexKey().getKey()))
            {
                throw new IllegalArgumentException("primary resolve response order does not match tag index request");
            }
            long rowId = resolved.getRowId();
            IndexProto.IndexKey previousKey = primaryKeysByRowId.put(rowId, resolved.getIndexKey());
            if (previousKey != null && !previousKey.equals(resolved.getIndexKey()))
            {
                throw new IllegalArgumentException("multiple primary keys resolve to the same row id: " + rowId);
            }
            primaryKeyRowIds.put(ByteBuffer.wrap(resolved.getIndexKey().getKey().toByteArray()), rowId);
            IndexProto.RowLocation location = resolved.getRowLocation();
            rowLocations.put(rowId, new PixelsTagCompactionUpdateMap.Location(
                    location.getFileId(), location.getRgId(), location.getRgRowOffset()));
        }
        return resolvedEntries.size();
    }

    static Map<Long, PixelsTagCompactionUpdateMap.Location> buildRowLocationsByRowId(
            List<IndexProto.ResolvePrimaryEntry> resolvedEntries)
    {
        requireNonNull(resolvedEntries, "resolvedEntries is null");
        Map<Long, PixelsTagCompactionUpdateMap.Location> rowLocations =
                new HashMap<>(resolvedEntries.size() * 4 / 3 + 1);
        for (IndexProto.ResolvePrimaryEntry resolved : resolvedEntries)
        {
            IndexProto.RowLocation location = resolved.getRowLocation();
            rowLocations.put(resolved.getRowId(), new PixelsTagCompactionUpdateMap.Location(
                    location.getFileId(), location.getRgId(), location.getRgRowOffset()));
        }
        return rowLocations;
    }

    Map<Long, IndexProto.IndexKey> getPrimaryKeysByRowId()
    {
        return java.util.Collections.emptyMap();
    }

    long getPrimaryResolveRowCount()
    {
        return primaryResolveRowCount;
    }

    int getPrimaryResolveRpcCount()
    {
        return primaryResolveRpcCount;
    }

    long getPrimaryResolveNanos()
    {
        return primaryResolveNanos;
    }

    static long lookupPrimaryRowId(long tableId, long indexId, ByteString encodedPrimaryKey,
            PrimaryLookup lookup)
            throws SinglePointIndexException
    {
        IndexProto.IndexKey key = IndexProto.IndexKey.newBuilder()
                .setTableId(tableId)
                .setIndexId(indexId)
                .setKey(encodedPrimaryKey)
                .setTimestamp(Long.MAX_VALUE)
                .build();
        return lookup.get(key, IndexUtils.getBucketIdFromByteBuffer(encodedPrimaryKey));
    }

    int compact() throws IOException, MetadataException
    {
        if (sourcePaths.isEmpty())
        {
            throw new IllegalArgumentException("sourcePaths is empty");
        }

        relocationSpill = RelocationSpill.create();

        TypeDescription schema;
        io.pixelsdb.pixels.core.PixelsProto.CompressionKind compressionKind;
        int compressionBlockSize;
        int pixelStride;
        TimeZone timeZone;
        PixelsFooterCache footerCache = new PixelsFooterCache();
        PixelsReader firstReader = PixelsReaderImpl.newBuilder()
                .setStorage(inputStorage)
                .setPath(sourcePaths.get(0))
                .setPixelsFooterCache(footerCache)
                .build();
        try
        {
            schema = firstReader.getFileSchema();
            compressionKind = firstReader.getCompressionKind();
            compressionBlockSize = (int) firstReader.getCompressionBlockSize();
            pixelStride = (int) firstReader.getPixelStride();
            timeZone = TimeZone.getTimeZone(firstReader.getWriterTimeZone());
        }
        finally
        {
            firstReader.close();
        }

        Map<String, Integer> tagColumns = new LinkedHashMap<>();
        for (String configuredColumn : updateColumnNames)
        {
            String columnName = configuredColumn.isEmpty() ? tagColumnName : configuredColumn;
            int column = schema.getFieldNames().indexOf(columnName);
            if (column < 0)
            {
                for (int candidate = 0; candidate < schema.getFieldNames().size(); candidate++)
                {
                    if (schema.getFieldNames().get(candidate).equalsIgnoreCase(columnName))
                    {
                        column = candidate;
                        break;
                    }
                }
            }
            if (column < 0)
            {
                throw new IllegalArgumentException("tag column is not present in Pixels schema: " + columnName);
            }
            tagColumns.put(configuredColumn, column);
        }
        int[] primaryKeyOrdinals = resolvePrimaryKeyOrdinals(schema);

        ConfigFactory config = ConfigFactory.Instance();
        PixelsWriter writer = PixelsWriterImpl.newBuilder()
                .setSchema(schema)
                .setHasHiddenColumn(true)
                .setPixelStride(pixelStride)
                .setRowGroupSize(Integer.parseInt(config.getProperty("row.group.size")))
                .setCompressionKind(compressionKind)
                .setCompressionBlockSize(compressionBlockSize)
                .setTimeZone(timeZone)
                .setEncodingLevel(EncodingLevel.EL2)
                .setStorage(outputStorage)
                .setPath(targetPath)
                .setBlockSize(blockSize)
                .setReplication(replication)
                .setBlockPadding(false)
                .build();
        ExecutorService primaryResolveExecutor = PRIMARY_RESOLVE_PARALLELISM > 1 ?
                Executors.newFixedThreadPool(PRIMARY_RESOLVE_PARALLELISM) : null;
        boolean completed = false;
        try
        {
            OutputRowPosition outputPosition = new OutputRowPosition();
            for (String sourcePath : sourcePaths)
            {
                compactSource(schema, tagColumns, primaryKeyOrdinals, writer, sourcePath, footerCache,
                        outputPosition, primaryResolveExecutor);
            }
            writer.close();
            // PixelsWriterImpl finalizes the last row group while closing the
            // writer. Read the count only after close so the metadata catalog
            // does not publish a compact file with numRowGroup=0.
            relocationSpill.finish();
            completed = true;
            return writer.getNumRowGroup();
        }
        catch (IOException | RuntimeException e)
        {
            writer.abort();
            relocationSpill.cleanup();
            throw e;
        }
        finally
        {
            if (primaryResolveExecutor != null)
            {
                primaryResolveExecutor.shutdownNow();
            }
            if (!completed && relocationSpill != null)
            {
                relocationSpill.cleanup();
            }
        }
    }

    private void compactSource(
            TypeDescription schema,
            Map<String, Integer> tagColumns,
            int[] primaryKeyOrdinals,
            PixelsWriter writer,
            String sourcePath,
            PixelsFooterCache footerCache,
            OutputRowPosition outputPosition,
            ExecutorService primaryResolveExecutor)
            throws IOException, MetadataException
    {
        long sourceFileId = metadataService.getFileId(sourcePath);
        long sourceRows = 0L;
        int sourceBatchCount = 0;
        long readNanos = 0L;
        long primaryKeyNanos = 0L;
        long updateNanos = 0L;
        long writerNanos = 0L;
        PixelsReader reader = PixelsReaderImpl.newBuilder()
                .setStorage(inputStorage)
                .setPath(sourcePath)
                .setPixelsFooterCache(footerCache)
                .build();
        try
        {
            String[] columns = schema.getFieldNames().toArray(new String[0]);
            List<IndexProto.IndexKey> pendingPrimaryKeys = new ArrayList<>(MAX_PRIMARY_RESOLUTION_KEYS_PER_RPC);
            List<IndexProto.RowLocation> pendingOutputLocations =
                    new ArrayList<>(MAX_PRIMARY_RESOLUTION_KEYS_PER_RPC);
            // Keep only a bounded number of RPC batches and protobuf response
            // graphs live at once.  The previous implementation appended every
            // submitted future until the whole output finished, so a large
            // source file retained all resolved entries even after they had
            // already been recorded into the relocation maps.
            Deque<PendingPrimaryResolution> pendingResolutions = new ArrayDeque<>();
            for (int rowGroupId = 0; rowGroupId < reader.getRowGroupNum(); rowGroupId++)
            {
                PixelsReaderOption option = new PixelsReaderOption()
                        .includeCols(columns)
                        .exposeHiddenColumn(true)
                        .rgRange(rowGroupId, 1);
                PixelsRecordReader recordReader = reader.read(option);
                int rowOffset = 0;
                int loadedUpdateBlockId = -1;
                Map<Integer, Map<String, byte[]>> rowGroupUpdates = java.util.Collections.emptyMap();
                while (true)
                {
                    long readStartNanos = System.nanoTime();
                    VectorizedRowBatch rowBatch = recordReader.readBatch(READ_BATCH_SIZE);
                    readNanos += System.nanoTime() - readStartNanos;
                    if (rowBatch.size > 0)
                    {
                        sourceRows += rowBatch.size;
                        sourceBatchCount++;
                        if (updateSpill != null)
                        {
                            int updateBlockId = rowOffset / TAG_UPDATE_BLOCK_ROWS;
                            if (updateBlockId != loadedUpdateBlockId)
                            {
                                rowGroupUpdates = updateSpill.load(sourceFileId, rowGroupId,
                                        updateBlockId);
                                loadedUpdateBlockId = updateBlockId;
                            }
                        }
                        else
                        {
                            rowGroupUpdates = updatesByFileAndRowGroup
                                    .getOrDefault(sourceFileId, java.util.Collections.emptyMap())
                                    .get(rowGroupId);
                        }
                        long primaryKeyStartNanos = System.nanoTime();
                        for (int position = 0; position < rowBatch.size; position++)
                        {
                            ByteString primaryKey = ByteString.copyFrom(PrimaryKeyBytes.fromColumnVectors(
                                    primaryKeyTypes, rowBatch.cols, primaryKeyOrdinals, position));
                            pendingPrimaryKeys.add(IndexProto.IndexKey.newBuilder()
                                    .setTableId(primaryTableId)
                                    .setIndexId(primaryIndexId)
                                    .setKey(primaryKey)
                                    .setTimestamp(Long.MAX_VALUE)
                                    .build());
                            pendingOutputLocations.add(outputPosition.location(0, position));
                        }
                        primaryKeyNanos += System.nanoTime() - primaryKeyStartNanos;
                        long updateStartNanos = System.nanoTime();
                        applyUpdates(rowBatch, rowOffset, tagColumns, schema, rowGroupUpdates);
                        updateNanos += System.nanoTime() - updateStartNanos;
                        attachHiddenColumn(rowBatch);
                        long writerStartNanos = System.nanoTime();
                        boolean rowGroupRemainsOpen = writer.addRowBatch(rowBatch);
                        writerNanos += System.nanoTime() - writerStartNanos;
                        outputPosition.advance(rowBatch.size, !rowGroupRemainsOpen);
                        rowOffset += rowBatch.size;
                        if (sourceBatchCount % 100 == 0)
                        {
                            System.out.println("[PIXELS_COMPACTION_ROW_PROGRESS] source=" + sourcePath +
                                    " rows=" + sourceRows +
                                    " read_ms=" + readNanos / 1_000_000.0 +
                                    " primary_key_ms=" + primaryKeyNanos / 1_000_000.0 +
                                    " update_ms=" + updateNanos / 1_000_000.0 +
                                    " writer_ms=" + writerNanos / 1_000_000.0);
                        }
                        if (pendingPrimaryKeys.size() >= MAX_PRIMARY_RESOLUTION_KEYS_PER_RPC)
                        {
                            if (primaryResolveExecutor == null)
                            {
                                resolveAndRecordPrimaryRows(pendingPrimaryKeys, pendingOutputLocations);
                            }
                            else
                            {
                                submitPrimaryResolution(pendingPrimaryKeys, pendingOutputLocations,
                                        primaryResolveExecutor, pendingResolutions);
                                if (pendingResolutions.size() >= PRIMARY_RESOLVE_PARALLELISM)
                                {
                                    awaitOnePrimaryResolution(pendingResolutions.removeFirst());
                                }
                            }
                        }
                    }
                    if (rowBatch.endOfFile)
                    {
                        break;
                    }
                }
            }
            if (primaryResolveExecutor == null)
            {
                resolveAndRecordPrimaryRows(pendingPrimaryKeys, pendingOutputLocations);
            }
            else
            {
                submitPrimaryResolution(pendingPrimaryKeys, pendingOutputLocations,
                        primaryResolveExecutor, pendingResolutions);
                awaitPrimaryResolutions(pendingResolutions);
            }
            System.out.println("[PIXELS_COMPACTION_ROW_METRIC] source=" + sourcePath +
                    " rows=" + sourceRows +
                    " batches=" + sourceBatchCount +
                    " read_ms=" + readNanos / 1_000_000.0 +
                    " primary_key_ms=" + primaryKeyNanos / 1_000_000.0 +
                    " update_ms=" + updateNanos / 1_000_000.0 +
                    " writer_ms=" + writerNanos / 1_000_000.0);
        }
        finally
        {
            reader.close();
        }
    }

    private void submitPrimaryResolution(
            List<IndexProto.IndexKey> primaryKeys,
            List<IndexProto.RowLocation> outputLocations,
            ExecutorService primaryResolveExecutor,
            Deque<PendingPrimaryResolution> pendingResolutions)
    {
        if (primaryKeys.isEmpty())
        {
            return;
        }
        List<IndexProto.IndexKey> keyBatch = List.copyOf(primaryKeys);
        List<IndexProto.RowLocation> locationBatch = List.copyOf(outputLocations);
        Future<PrimaryResolutionResult> future = primaryResolveExecutor.submit(
                () -> resolvePrimaryBatch(keyBatch));
        pendingResolutions.add(new PendingPrimaryResolution(keyBatch, locationBatch, future));
        primaryKeys.clear();
        outputLocations.clear();
    }

    private void awaitPrimaryResolutions(Deque<PendingPrimaryResolution> pendingResolutions)
            throws IOException
    {
        PendingPrimaryResolution pending;
        while ((pending = pendingResolutions.pollFirst()) != null)
        {
            awaitOnePrimaryResolution(pending);
        }
    }

    private void awaitOnePrimaryResolution(PendingPrimaryResolution pending)
            throws IOException
    {
        try
        {
            recordPrimaryResolution(pending.keys, pending.outputLocations, pending.future.get());
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while resolving primary rows during tag-aware compaction", e);
        }
        catch (ExecutionException e)
        {
            Throwable cause = e.getCause();
            if (cause instanceof IOException)
            {
                throw (IOException) cause;
            }
            throw new IOException("failed to resolve primary rows during tag-aware compaction", cause);
        }
    }

    private PrimaryResolutionResult resolvePrimaryBatch(List<IndexProto.IndexKey> primaryKeys)
            throws IOException
    {
        long start = System.nanoTime();
        try
        {
            List<IndexProto.ResolvePrimaryEntry> resolvedEntries = indexService.resolvePrimaryEntries(
                    primaryTableId, primaryIndexId, primaryKeys);
            return new PrimaryResolutionResult(resolvedEntries, System.nanoTime() - start);
        }
        catch (IndexException e)
        {
            throw new IOException("failed to resolve primary rows during tag-aware compaction", e);
        }
    }

    private void recordPrimaryResolution(
            List<IndexProto.IndexKey> primaryKeys,
            List<IndexProto.RowLocation> outputLocations,
            PrimaryResolutionResult result)
            throws IOException
    {
        primaryResolveNanos += result.rpcNanos;
        primaryResolveRpcCount++;
        primaryResolveRowCount += result.entries.size();
        recordResolvedRowsToSpill(result.entries, outputLocations, relocationSpill);
    }

    private void resolveAndRecordPrimaryRows(
            List<IndexProto.IndexKey> primaryKeys,
            List<IndexProto.RowLocation> outputLocations)
            throws IOException
    {
        if (primaryKeys.isEmpty())
        {
            return;
        }
        try
        {
            recordPrimaryResolution(primaryKeys, outputLocations, resolvePrimaryBatch(primaryKeys));
        }
        finally
        {
            primaryKeys.clear();
            outputLocations.clear();
        }
    }

    static void recordResolvedRows(
            List<IndexProto.ResolvePrimaryEntry> resolvedEntries,
            List<IndexProto.RowLocation> outputLocations,
            Map<Long, IndexProto.RowLocation> relocatedLocations,
            Map<Long, IndexProto.IndexKey> primaryKeysByRowId)
    {
        requireNonNull(resolvedEntries, "resolvedEntries is null");
        requireNonNull(outputLocations, "outputLocations is null");
        requireNonNull(relocatedLocations, "relocatedLocations is null");
        requireNonNull(primaryKeysByRowId, "primaryKeysByRowId is null");
        if (resolvedEntries.size() != outputLocations.size())
        {
            throw new IllegalArgumentException("primary resolve response size does not match the source batch");
        }
        for (int i = 0; i < resolvedEntries.size(); i++)
        {
            IndexProto.ResolvePrimaryEntry resolved = resolvedEntries.get(i);
            if (resolved.getRowId() < 0 || !resolved.hasIndexKey())
            {
                throw new IllegalArgumentException("primary resolve response contains an invalid row");
            }
            relocatedLocations.put(resolved.getRowId(), outputLocations.get(i));
            primaryKeysByRowId.put(resolved.getRowId(), resolved.getIndexKey());
        }
    }

    private static void recordResolvedRowsToSpill(
            List<IndexProto.ResolvePrimaryEntry> resolvedEntries,
            List<IndexProto.RowLocation> outputLocations,
            RelocationSpill relocationSpill)
            throws IOException
    {
        requireNonNull(resolvedEntries, "resolvedEntries is null");
        requireNonNull(outputLocations, "outputLocations is null");
        requireNonNull(relocationSpill, "relocationSpill is null");
        if (resolvedEntries.size() != outputLocations.size())
        {
            throw new IllegalArgumentException("primary resolve response size does not match the source batch");
        }
        for (int i = 0; i < resolvedEntries.size(); i++)
        {
            IndexProto.ResolvePrimaryEntry resolved = resolvedEntries.get(i);
            if (resolved.getRowId() < 0 || !resolved.hasIndexKey())
            {
                throw new IllegalArgumentException("primary resolve response contains an invalid row");
            }
            relocationSpill.append(resolved.getRowId(), resolved.getIndexKey(), outputLocations.get(i));
        }
    }

    private int[] resolvePrimaryKeyOrdinals(TypeDescription schema)
    {
        int[] ordinals = new int[primaryKeyColumnNames.size()];
        List<String> fieldNames = schema.getFieldNames();
        for (int i = 0; i < primaryKeyColumnNames.size(); i++)
        {
            String primaryKeyColumnName = primaryKeyColumnNames.get(i);
            int ordinal = fieldNames.indexOf(primaryKeyColumnName);
            if (ordinal < 0)
            {
                for (int candidate = 0; candidate < fieldNames.size(); candidate++)
                {
                    if (fieldNames.get(candidate).equalsIgnoreCase(primaryKeyColumnName))
                    {
                        ordinal = candidate;
                        break;
                    }
                }
            }
            if (ordinal < 0)
            {
                throw new IllegalArgumentException(
                        "primary-key column is not present in the Pixels schema: " + primaryKeyColumnName);
            }
            ordinals[i] = ordinal;
        }
        return ordinals;
    }

    Map<Long, IndexProto.RowLocation> getRelocatedLocations()
    {
        return java.util.Collections.emptyMap();
    }

    RelocationSpill getRelocationSpill()
    {
        if (relocationSpill == null)
        {
            throw new IllegalStateException("relocation spill is not initialized");
        }
        return relocationSpill;
    }

    static final class OutputRowPosition
    {
        private int rowGroupId;
        private int rowOffset;

        IndexProto.RowLocation location(long fileId, int position)
        {
            return IndexProto.RowLocation.newBuilder()
                    .setFileId(fileId)
                    .setRgId(rowGroupId)
                    .setRgRowOffset(rowOffset + position)
                    .build();
        }

        void advance(int rows, boolean rowGroupClosed)
        {
            if (rowGroupClosed)
            {
                rowGroupId++;
                rowOffset = 0;
            }
            else
            {
                rowOffset += rows;
            }
        }
    }

    private void applyUpdates(
            VectorizedRowBatch rowBatch,
            int rowOffset,
            Map<String, Integer> tagColumns,
            TypeDescription schema,
            Map<Integer, Map<String, byte[]>> rowGroupUpdates)
    {
        if (rowGroupUpdates == null || rowGroupUpdates.isEmpty())
        {
            return;
        }
        for (int position = 0; position < rowBatch.size; position++)
        {
            Map<String, byte[]> columnUpdates = rowGroupUpdates.get(rowOffset + position);
            if (columnUpdates != null)
            {
                for (Map.Entry<String, byte[]> update : columnUpdates.entrySet())
                {
                    int tagColumn = tagColumns.get(update.getKey());
                    setValue(rowBatch.cols[tagColumn], schema.getChildren().get(tagColumn),
                            position, update.getValue());
                }
            }
        }
    }

    private static void attachHiddenColumn(VectorizedRowBatch rowBatch)
    {
        if (rowBatch.hiddenColumnVector == null)
        {
            throw new IllegalArgumentException("source Pixels file has no readable hidden column");
        }
        rowBatch.cols = Arrays.copyOf(rowBatch.cols, rowBatch.cols.length + 1);
        rowBatch.cols[rowBatch.cols.length - 1] = rowBatch.hiddenColumnVector;
        rowBatch.numCols = rowBatch.cols.length;
        rowBatch.projectionSize = rowBatch.cols.length;
    }

    private static void setValue(ColumnVector target, TypeDescription type, int position, byte[] value)
    {
        target.isNull[position] = false;
        switch (type.getCategory())
        {
            case VARCHAR:
            case CHAR:
            case STRING:
            case BINARY:
            case VARBINARY:
                ((BinaryColumnVector) target).setVal(position, value);
                return;
            case BOOLEAN:
                ((BooleanColumnVector) target).vector[position] = (byte) (value[0] != 0 ? 1 : 0);
                return;
            case BYTE:
                ((ByteColumnVector) target).vector[position] = value[0];
                return;
            case SHORT:
                ((ShortColumnVector) target).vector[position] = ByteBuffer.wrap(value).getShort();
                return;
            case INT:
                ((IntColumnVector) target).vector[position] = ByteBuffer.wrap(value).getInt();
                return;
            case LONG:
                ((LongColumnVector) target).vector[position] = ByteBuffer.wrap(value).getLong();
                return;
            case FLOAT:
                ((FloatColumnVector) target).vector[position] = ByteBuffer.wrap(value).getInt();
                return;
            case DOUBLE:
                ((DoubleColumnVector) target).vector[position] = ByteBuffer.wrap(value).getLong();
                return;
            case DECIMAL:
                if (type.getPrecision() <= TypeDescription.MAX_SHORT_DECIMAL_PRECISION)
                {
                    if (value.length != Long.BYTES)
                    {
                        throw new IllegalArgumentException("short decimal tag requires " +
                                Long.BYTES + " bytes, got " + value.length);
                    }
                    ((DecimalColumnVector) target).vector[position] = ByteBuffer.wrap(value).getLong();
                }
                else
                {
                    if (value.length != 2 * Long.BYTES)
                    {
                        throw new IllegalArgumentException("long decimal tag requires " +
                                (2 * Long.BYTES) + " bytes, got " + value.length);
                    }
                    ByteBuffer buffer = ByteBuffer.wrap(value);
                    LongDecimalColumnVector decimal = (LongDecimalColumnVector) target;
                    decimal.vector[position * 2] = buffer.getLong();
                    decimal.vector[position * 2 + 1] = buffer.getLong();
                }
                return;
            default:
                throw new IllegalArgumentException("unsupported tag column type: " + type.getCategory());
        }
    }

    private static final class PendingPrimaryResolution
    {
        private final List<IndexProto.IndexKey> keys;
        private final List<IndexProto.RowLocation> outputLocations;
        private final Future<PrimaryResolutionResult> future;

        private PendingPrimaryResolution(
                List<IndexProto.IndexKey> keys,
                List<IndexProto.RowLocation> outputLocations,
                Future<PrimaryResolutionResult> future)
        {
            this.keys = keys;
            this.outputLocations = outputLocations;
            this.future = future;
        }
    }

    private static final class PrimaryResolutionResult
    {
        private final List<IndexProto.ResolvePrimaryEntry> entries;
        private final long rpcNanos;

        private PrimaryResolutionResult(List<IndexProto.ResolvePrimaryEntry> entries, long rpcNanos)
        {
            this.entries = entries;
            this.rpcNanos = rpcNanos;
        }
    }
}
