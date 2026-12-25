/*
 * Copyright 2026 PixelsDB.
 */
package io.pixelsdb.pixels.cli.executor;

import com.google.protobuf.ByteString;
import io.pixelsdb.pixels.common.index.service.IndexService;
import io.pixelsdb.pixels.index.IndexProto;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

class CompactExecutorRelocationSpillTest
{
    @Test
    void relocationSpillRoundTripsRecordsWithoutRetainingMaps() throws Exception
    {
        PixelsTagCompactor.RelocationSpill spill = PixelsTagCompactor.RelocationSpill.create();
        try
        {
            spill.append(11L, primaryKey("key-11"), location(1, 2));
            spill.append(12L, primaryKey("key-12"), location(3, 4));
            spill.finish();

            List<String> records = new ArrayList<>();
            spill.forEach((rowId, key, rowLocation) -> records.add(
                    rowId + ":" + key.getKey().toStringUtf8() + ":" +
                            rowLocation.getRgId() + ":" + rowLocation.getRgRowOffset()));

            assertEquals(List.of("11:key-11:1:2", "12:key-12:3:4"), records);
            assertEquals(2, spill.size());
        }
        finally
        {
            spill.cleanup();
        }
    }

    @Test
    void relocationSpillPublishesRowsInBoundedBucketBatches() throws Exception
    {
        IndexService indexService = mock(IndexService.class);
        List<List<IndexProto.PrimaryIndexEntry>> batches = new ArrayList<>();
        doAnswer(invocation -> {
            batches.add(List.copyOf(invocation.getArgument(2)));
            return true;
        }).when(indexService).putPrimaryIndexEntries(anyLong(), anyLong(), anyList(), any());

        PixelsTagCompactor.RelocationSpill spill = PixelsTagCompactor.RelocationSpill.create();
        try
        {
            spill.append(11L, primaryKey("key-11"), location(1, 2));
            spill.append(12L, primaryKey("key-12"), location(3, 4));
            spill.finish();

            int rpcCount = CompactExecutor.updatePrimaryIndexLocations(
                    indexService, 101L, 202L, 303L, spill);

            assertEquals(2, batches.stream().mapToInt(List::size).sum());
            assertEquals(batches.size(), rpcCount);
            assertEquals(303L, batches.get(0).get(0).getRowLocation().getFileId());
        }
        finally
        {
            spill.cleanup();
        }
    }

    private static IndexProto.IndexKey primaryKey(String value)
    {
        return IndexProto.IndexKey.newBuilder()
                .setTableId(101L)
                .setIndexId(202L)
                .setKey(ByteString.copyFromUtf8(value))
                .setTimestamp(Long.MAX_VALUE)
                .build();
    }

    private static IndexProto.RowLocation location(int rowGroupId, int rowOffset)
    {
        return IndexProto.RowLocation.newBuilder()
                .setRgId(rowGroupId)
                .setRgRowOffset(rowOffset)
                .build();
    }
}
