/*
 * Copyright 2026 PixelsDB.
 *
 * This file is part of Pixels.
 */
package io.pixelsdb.pixels.index.rocksdb;

import io.pixelsdb.pixels.index.IndexProto;
import org.rocksdb.ColumnFamilyHandle;
import org.rocksdb.RocksDB;
import org.rocksdb.RocksDBException;
import org.rocksdb.RocksIterator;
import org.rocksdb.WriteBatch;
import org.rocksdb.WriteOptions;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.function.Consumer;

import static java.util.Objects.requireNonNull;

/**
 * Persistent storage for the V2 shared UPDATE batches.
 *
 * <p>Each batch is one RocksDB value.  The row set and all changed column
 * values are therefore persisted once, instead of expanding the same primary
 * key vector into one tag-index value per column.  This class intentionally
 * does not materialize a tag-to-primary-key view; that is the legacy index's
 * responsibility and will be consumed separately while the V2 path is being
 * validated.</p>
 */
public final class PixelsUpdateBatchIndex implements Closeable
{
    public static final int UPDATE_BATCH_VNODE_ID = -2;
    private static final byte KEY_MARKER = 0x55;

    private final long tableId;
    private final RocksDB rocksDB;
    private final ColumnFamilyHandle columnFamilyHandle;
    private final WriteOptions writeOptions;
    private final boolean ownsFactoryReference;

    public PixelsUpdateBatchIndex(long tableId, long indexId)
            throws RocksDBException, io.pixelsdb.pixels.common.exception.SinglePointIndexException
    {
        this.tableId = tableId;
        this.columnFamilyHandle = RocksDBFactory.getOrCreateColumnFamily(
                tableId, indexId, UPDATE_BATCH_VNODE_ID);
        this.rocksDB = RocksDBFactory.getOpenRocksDB(tableId);
        this.writeOptions = new WriteOptions();
        this.ownsFactoryReference = true;
    }

    public synchronized void appendBatch(List<IndexProto.UpdateBatch> batches)
            throws RocksDBException
    {
        requireNonNull(batches, "batches is null");
        if (batches.isEmpty())
        {
            return;
        }
        try (WriteBatch writeBatch = new WriteBatch())
        {
            for (IndexProto.UpdateBatch batch : batches)
            {
                requireNonNull(batch, "batch is null");
                if (batch.getBatchId() == 0)
                {
                    throw new IllegalArgumentException("UpdateBatch.batchId must be positive");
                }
                if (!batch.hasRowSet() || batch.getRowSet().getRowSetId() == 0)
                {
                    throw new IllegalArgumentException("UpdateBatch.rowSet must have a positive rowSetId");
                }
                writeBatch.put(columnFamilyHandle, key(batch.getBatchId()), batch.toByteArray());
            }
            rocksDB.write(writeOptions, writeBatch);
        }
    }

    public void forEach(Consumer<IndexProto.UpdateBatch> consumer) throws RocksDBException
    {
        requireNonNull(consumer, "consumer is null");
        try (RocksIterator iterator = rocksDB.newIterator(columnFamilyHandle))
        {
            iterator.seek(new byte[] {KEY_MARKER});
            while (iterator.isValid() && iterator.key().length == 1 + Long.BYTES &&
                    iterator.key()[0] == KEY_MARKER)
            {
                try
                {
                    consumer.accept(IndexProto.UpdateBatch.parseFrom(iterator.value()));
                }
                catch (com.google.protobuf.InvalidProtocolBufferException e)
                {
                    throw new RocksDBException("invalid persisted UpdateBatch protobuf: " + e.getMessage());
                }
                iterator.next();
            }
        }
    }

    private static byte[] key(long batchId)
    {
        return ByteBuffer.allocate(1 + Long.BYTES).put(KEY_MARKER).putLong(batchId).array();
    }

    @Override
    public void close() throws IOException
    {
        writeOptions.close();
        if (ownsFactoryReference)
        {
            RocksDBFactory.close(tableId);
        }
    }
}
