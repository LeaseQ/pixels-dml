/*
 * Copyright 2026 PixelsDB.
 *
 * This file is part of Pixels.
 */
package io.pixelsdb.pixels.common.index;

import io.pixelsdb.pixels.index.IndexProto;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class UpdateBatchRowSetCodecTest
{
    @Test
    void encodesContiguousRowsAsOneInterval()
    {
        List<Long> rows = new ArrayList<>();
        for (long rowId = 100; rowId < 110; rowId++)
        {
            rows.add(rowId);
        }

        IndexProto.RowSet rowSet = UpdateBatchRowSetCodec.encode(7L, rows);

        assertEquals(IndexProto.RowSetEncoding.ROW_SET_ENCODING_INTERVAL, rowSet.getEncoding());
        assertEquals(100L, rowSet.getRowIdStart());
        assertEquals(10L, rowSet.getRowCount());
        assertEquals(rows, UpdateBatchRowSetCodec.decode(rowSet));
    }

    @Test
    void encodesSparseSortedRowsAsDeltaVarints()
    {
        List<Long> rows = List.of(2L, 9L, 100L, 101L, 1000L);

        IndexProto.RowSet rowSet = UpdateBatchRowSetCodec.encode(8L, rows);

        assertEquals(IndexProto.RowSetEncoding.ROW_SET_ENCODING_DELTA_VARINT, rowSet.getEncoding());
        assertEquals(rows, UpdateBatchRowSetCodec.decode(rowSet));
        // The encoding stores one shared row set, not one primary-key vector per column.
        IndexProto.UpdateBatch batch = IndexProto.UpdateBatch.newBuilder()
                .setTableId(11L)
                .setIndexId(12L)
                .setBatchId(13L)
                .setTransactionTimestamp(14L)
                .setRowSet(rowSet)
                .addValues(IndexProto.UpdateBatchValue.newBuilder()
                        .setColumnName("tag_1_type").setTag(com.google.protobuf.ByteString.copyFromUtf8("a")))
                .addValues(IndexProto.UpdateBatchValue.newBuilder()
                        .setColumnName("tag_1_para").setTag(com.google.protobuf.ByteString.copyFromUtf8("b")))
                .build();
        assertEquals(2, batch.getValuesCount());
        assertEquals(rowSet, batch.getRowSet());
    }

    @Test
    void rejectsDuplicateOrUnsortedRows()
    {
        assertThrows(IllegalArgumentException.class,
                () -> UpdateBatchRowSetCodec.encode(1L, List.of(2L, 2L)));
        assertThrows(IllegalArgumentException.class,
                () -> UpdateBatchRowSetCodec.encode(1L, List.of(3L, 2L)));
    }

    @Test
    void detectsCorruptedPayload()
    {
        IndexProto.RowSet rowSet = UpdateBatchRowSetCodec.encode(1L, List.of(2L, 9L, 100L));
        IndexProto.RowSet corrupted = rowSet.toBuilder()
                .setPayload(com.google.protobuf.ByteString.copyFrom(new byte[] {1, 2, 3}))
                .build();
        assertThrows(IllegalArgumentException.class, () -> UpdateBatchRowSetCodec.decode(corrupted));
    }
}
