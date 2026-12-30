/*
 * Copyright 2026 PixelsDB.
 *
 * This file is part of Pixels.
 */
package io.pixelsdb.pixels.cli.executor;

import com.google.protobuf.ByteString;
import io.pixelsdb.pixels.common.index.service.IndexService;
import io.pixelsdb.pixels.common.index.UpdateBatchRowSetCodec;
import io.pixelsdb.pixels.common.metadata.MetadataService;
import io.pixelsdb.pixels.common.physical.Storage;
import io.pixelsdb.pixels.core.TypeDescription;
import io.pixelsdb.pixels.index.IndexProto;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

class PixelsTagCompactorSnapshotTest
{
    @Test
    void buildsSnapshotFromSharedUpdateBatchesWithoutPrimaryKeyOrdinals() throws Exception
    {
        int rowCount = PixelsTagCompactor.MAX_PRIMARY_RESOLUTION_KEYS_PER_RPC + 1;
        List<Long> rowIds = new ArrayList<>(rowCount);
        for (long rowId = 0; rowId < rowCount; rowId++)
        {
            rowIds.add(10_000L + rowId);
        }
        IndexProto.UpdateBatch batch = IndexProto.UpdateBatch.newBuilder()
                .setTableId(1L)
                .setIndexId(2L)
                .setBatchId(7L)
                .setRowSet(UpdateBatchRowSetCodec.encode(7L, rowIds))
                .addValues(IndexProto.UpdateBatchValue.newBuilder()
                        .setColumnName("tag_a")
                        .setTag(ByteString.copyFromUtf8("vip"))
                        .build())
                .build();

        IndexService indexService = mock(IndexService.class);
        doAnswer(invocation -> {
            IndexService.UpdateBatchConsumer consumer = invocation.getArgument(2);
            consumer.accept(batch);
            return null;
        }).when(indexService).forEachUpdateBatch(anyLong(), anyLong(), any());
        List<Integer> requestSizes = new ArrayList<>();
        doAnswer(invocation -> {
            List<Long> request = invocation.getArgument(1);
            requestSizes.add(request.size());
            return request.stream().map(rowId -> IndexProto.RowIdLocation.newBuilder()
                    .setRowId(rowId)
                    .setRowLocation(IndexProto.RowLocation.newBuilder()
                            .setFileId(100L).setRgId(0).setRgRowOffset(rowId.intValue()))
                    .build()).collect(Collectors.toList());
        }).when(indexService).resolveRowLocations(anyLong(), any());

        PixelsTagCompactor.TagIndexSnapshot snapshot = PixelsTagCompactor.prepareUpdateBatchSnapshot(
                indexService, 1L, 2L, List.of("tag_a"));
        try
        {
            assertEquals(List.of(PixelsTagCompactor.MAX_PRIMARY_RESOLUTION_KEYS_PER_RPC, 1), requestSizes);
            assertEquals(rowCount, snapshot.getTaggedRowCount());
            assertEquals(1, snapshot.getTagEntryCount());
            assertEquals(rowCount, snapshot.getUpdateLocationCount());
        }
        finally
        {
            snapshot.cleanup();
        }
    }

    @Test
    void laterUpdateBatchWinsWhenBatchesResolveToTheSamePhysicalRow() throws Exception
    {
        IndexService indexService = mock(IndexService.class);
        doAnswer(invocation -> {
            IndexService.UpdateBatchConsumer consumer = invocation.getArgument(2);
            for (long batchId = 1; batchId <= 2; batchId++)
            {
                consumer.accept(IndexProto.UpdateBatch.newBuilder()
                        .setTableId(1L)
                        .setIndexId(2L)
                        .setBatchId(batchId)
                        .setRowSet(UpdateBatchRowSetCodec.encode(batchId, List.of(7L)))
                        .addValues(IndexProto.UpdateBatchValue.newBuilder()
                                .setColumnName("tag_a")
                                .setTag(ByteString.copyFromUtf8(batchId == 1 ? "old" : "new"))
                                .build())
                        .build());
            }
            return null;
        }).when(indexService).forEachUpdateBatch(anyLong(), anyLong(), any());
        doAnswer(invocation -> List.of(IndexProto.RowIdLocation.newBuilder()
                .setRowId(7L)
                .setRowLocation(IndexProto.RowLocation.newBuilder()
                        .setFileId(100L).setRgId(0).setRgRowOffset(0))
                .build())).when(indexService).resolveRowLocations(anyLong(), any());

        PixelsTagCompactor.TagIndexSnapshot snapshot = PixelsTagCompactor.prepareUpdateBatchSnapshot(
                indexService, 1L, 2L, List.of("tag_a"));
        try
        {
            Map<Integer, Map<String, byte[]>> updates = snapshot.getUpdateSpill().load(100L, 0, 0);
            assertEquals("new", new String(updates.get(0).get("tag_a"), java.nio.charset.StandardCharsets.UTF_8));
        }
        finally
        {
            snapshot.cleanup();
        }
    }

    @Test
    void resolvesTagRowsInBoundedBatchesAndProducesOneReusableSnapshot() throws Exception
    {
        int rowCount = PixelsTagCompactor.MAX_PRIMARY_RESOLUTION_KEYS_PER_RPC + 1;
        List<IndexProto.TagIndexEntry> tagEntries = new ArrayList<>(rowCount);
        for (int row = 0; row < rowCount; row++)
        {
            tagEntries.add(IndexProto.TagIndexEntry.newBuilder()
                    .setTag(ByteString.copyFromUtf8("tag-" + row))
                    .addPrimaryKeys(ByteString.copyFromUtf8("key-" + row))
                    .build());
        }

        IndexService indexService = mock(IndexService.class);
        List<Integer> requestSizes = new ArrayList<>();
        doAnswer(invocation -> {
            List<IndexProto.IndexKey> keys = invocation.getArgument(2);
            requestSizes.add(keys.size());
            List<IndexProto.ResolvePrimaryEntry> resolved = new ArrayList<>(keys.size());
            for (int i = 0; i < keys.size(); i++)
            {
                IndexProto.IndexKey key = keys.get(i);
                resolved.add(IndexProto.ResolvePrimaryEntry.newBuilder()
                        .setIndexKey(key)
                        .setRowId(rowId(key))
                        .setRowLocation(IndexProto.RowLocation.newBuilder()
                                .setFileId(100L)
                                .setRgId(0)
                                .setRgRowOffset((int) rowId(key))
                                .build())
                        .build());
            }
            return resolved;
        }).when(indexService).resolvePrimaryEntries(anyLong(), anyLong(), any());

        PixelsTagCompactor.TagIndexSnapshot snapshot = PixelsTagCompactor.prepareTagIndexSnapshot(
                tagEntries, 1L, 2L, indexService);

        assertEquals(List.of(PixelsTagCompactor.MAX_PRIMARY_RESOLUTION_KEYS_PER_RPC, 1), requestSizes);
        assertEquals(rowCount, snapshot.getTaggedRowCount());
        assertEquals(2, snapshot.getPrimaryResolveRpcCount());
        assertEquals(rowCount, snapshot.getPrimaryResolveRowCount());
        assertEquals(rowCount, snapshot.getUpdateLocationCount());
    }

    @Test
    void doesNotCopyTheFullTagSnapshotIntoEveryCompactionTask() throws Exception
    {
        IndexService indexService = mock(IndexService.class);
        doAnswer(invocation -> {
            List<IndexProto.IndexKey> keys = invocation.getArgument(2);
            return keys.stream()
                    .map(key -> IndexProto.ResolvePrimaryEntry.newBuilder()
                            .setIndexKey(key)
                            .setRowId(7L)
                            .setRowLocation(IndexProto.RowLocation.newBuilder()
                                    .setFileId(100L)
                                    .setRgId(0)
                                    .setRgRowOffset(0)
                                    .build())
                            .build())
                    .collect(Collectors.toList());
        }).when(indexService).resolvePrimaryEntries(anyLong(), anyLong(), any());
        PixelsTagCompactor.TagIndexSnapshot snapshot = PixelsTagCompactor.prepareTagIndexSnapshot(
                List.of(IndexProto.TagIndexEntry.newBuilder()
                        .setTag(ByteString.copyFromUtf8("vip"))
                        .addPrimaryKeys(ByteString.copyFromUtf8("key"))
                        .build()), 1L, 2L, indexService);

        PixelsTagCompactor compactor = PixelsTagCompactor.create(
                List.of("source"), mock(Storage.class), mock(Storage.class), "target", "tag",
                snapshot, 1L, 2L, indexService, List.of("id"),
                List.of(TypeDescription.fromString("long")), mock(MetadataService.class), 1L, (short) 1);

        assertEquals(0, compactor.getPrimaryKeysByRowId().size());
    }

    @Test
    void buildsSnapshotFromStreamingEntriesAndFiltersColumns() throws Exception
    {
        IndexService indexService = mock(IndexService.class);
        doAnswer(invocation -> {
            IndexService.TagIndexEntryConsumer consumer = invocation.getArgument(2);
            consumer.accept(IndexProto.TagIndexEntry.newBuilder()
                    .setColumnName("tag_a")
                    .setTag(ByteString.copyFromUtf8("a"))
                    .addPrimaryKeys(ByteString.copyFromUtf8("key"))
                    .build());
            consumer.accept(IndexProto.TagIndexEntry.newBuilder()
                    .setColumnName("tag_b")
                    .setTag(ByteString.copyFromUtf8("b"))
                    .addPrimaryKeys(ByteString.copyFromUtf8("key"))
                    .build());
            consumer.accept(IndexProto.TagIndexEntry.newBuilder()
                    .setColumnName("ignored")
                    .setTag(ByteString.copyFromUtf8("ignored"))
                    .addPrimaryKeys(ByteString.copyFromUtf8("key"))
                    .build());
            return null;
        }).when(indexService).forEachTagIndexEntry(anyLong(), anyLong(), any());
        doAnswer(invocation -> {
            List<IndexProto.IndexKey> keys = invocation.getArgument(2);
            return keys.stream()
                    .map(key -> IndexProto.ResolvePrimaryEntry.newBuilder()
                            .setIndexKey(key)
                            .setRowId(9L)
                            .setRowLocation(IndexProto.RowLocation.newBuilder()
                                    .setFileId(100L)
                                    .setRgId(0)
                                    .setRgRowOffset(0)
                                    .build())
                            .build())
                    .collect(Collectors.toList());
        }).when(indexService).resolvePrimaryEntries(anyLong(), anyLong(), any());

        PixelsTagCompactor.TagIndexSnapshot snapshot = PixelsTagCompactor.prepareTagIndexSnapshot(
                indexService, 1L, 2L, List.of("tag_a", "tag_b"));

        assertEquals(2, snapshot.getTagEntryCount());
        assertEquals(1, snapshot.getTaggedRowCount());
        assertEquals(1, snapshot.getUpdateLocationCount());
        assertEquals(1, snapshot.getPrimaryResolveRpcCount());
    }

    private static long rowId(IndexProto.IndexKey key)
    {
        String value = key.getKey().toStringUtf8();
        return Long.parseLong(value.substring("key-".length()));
    }
}
