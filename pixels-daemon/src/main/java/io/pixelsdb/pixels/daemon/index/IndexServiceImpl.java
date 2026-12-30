/*
 * Copyright 2025 PixelsDB.
 *
 * This file is part of Pixels.
 *
 * Pixels is free software: you can redistribute it and/or modify
 * it under the terms of the Affero GNU General Public License as
 * published by the Free Software Foundation, either version 3 of
 * the License, or (at your option) any later version.
 *
 * Pixels is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * Affero GNU General Public License for more details.
 *
 * You should have received a copy of the Affero GNU General Public
 * License along with Pixels.  If not, see
 * <https://www.gnu.org/licenses/>.
 */
package io.pixelsdb.pixels.daemon.index;

import io.grpc.stub.StreamObserver;
import io.pixelsdb.pixels.common.error.ErrorCode;
import io.pixelsdb.pixels.common.exception.MainIndexException;
import io.pixelsdb.pixels.common.exception.RowIdException;
import io.pixelsdb.pixels.common.exception.SinglePointIndexException;
import io.pixelsdb.pixels.common.index.*;
import io.pixelsdb.pixels.common.utils.IndexUtils;
import io.pixelsdb.pixels.index.IndexProto;
import io.pixelsdb.pixels.index.IndexServiceGrpc;
import io.pixelsdb.pixels.index.rocksdb.PixelsTagIndex;
import io.pixelsdb.pixels.index.rocksdb.PixelsTagIndexCodec;
import io.pixelsdb.pixels.index.rocksdb.PixelsUpdateBatchIndex;
import io.pixelsdb.pixels.index.rocksdb.RocksDBFactory;
import io.pixelsdb.pixels.index.rocksdb.TagIndexKeyCodec;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.rocksdb.RocksDBException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

/**
 * @author hank, Rolland1944
 * @create 2025-02-19
 */
public class IndexServiceImpl extends IndexServiceGrpc.IndexServiceImplBase
{
    private static final int GROUPED_PRIMARY_WRITE_THREADS = Math.max(1,
            Integer.getInteger("pixels.index.grouped.primary.write.threads", 32));
    /** Benchmark-only: use the new-row main-index contract for grouped INSERTs. */
    private static final boolean GROUPED_PRIMARY_NEW_MAIN_INDEX = Boolean.getBoolean(
            "pixels.index.grouped.primary.write.new-main-index");
    private static final Logger logger = LogManager.getLogger(IndexServiceImpl.class);
    private static final ExecutorService groupedPrimaryWriteExecutor = Executors.newFixedThreadPool(
            GROUPED_PRIMARY_WRITE_THREADS,
            runnable -> {
                Thread thread = new Thread(runnable, "Pixels-Grouped-Primary-Write");
                thread.setDaemon(true);
                return thread;
            });
    private final Map<TagIndexKey, PixelsTagIndex> tagIndexes = new HashMap<>();
    private final Map<TagIndexKey, PixelsUpdateBatchIndex> updateBatchIndexes = new HashMap<>();

    public IndexServiceImpl() { }

    private synchronized PixelsTagIndex getTagIndex(long tableId, long indexId)
            throws RocksDBException, SinglePointIndexException
    {
        TagIndexKey key = new TagIndexKey(tableId, indexId);
        PixelsTagIndex tagIndex = tagIndexes.get(key);
        if (tagIndex == null)
        {
            tagIndex = new PixelsTagIndex(tableId, indexId, 0);
            tagIndexes.put(key, tagIndex);
        }
        return tagIndex;
    }

    private synchronized void closeTagIndex(long tableId, long indexId)
    {
        PixelsTagIndex tagIndex = tagIndexes.remove(new TagIndexKey(tableId, indexId));
        if (tagIndex != null)
        {
            try
            {
                tagIndex.close();
            }
            catch (IOException e)
            {
                logger.warn("Failed to close tag index: tableId={}, indexId={}", tableId, indexId, e);
            }
        }
    }

    private synchronized PixelsUpdateBatchIndex getUpdateBatchIndex(long tableId, long indexId)
            throws RocksDBException, SinglePointIndexException
    {
        TagIndexKey key = new TagIndexKey(tableId, indexId);
        PixelsUpdateBatchIndex updateBatchIndex = updateBatchIndexes.get(key);
        if (updateBatchIndex == null)
        {
            updateBatchIndex = new PixelsUpdateBatchIndex(tableId, indexId);
            updateBatchIndexes.put(key, updateBatchIndex);
        }
        return updateBatchIndex;
    }

    private synchronized void closeUpdateBatchIndex(long tableId, long indexId)
    {
        PixelsUpdateBatchIndex updateBatchIndex = updateBatchIndexes.remove(new TagIndexKey(tableId, indexId));
        if (updateBatchIndex != null)
        {
            try
            {
                updateBatchIndex.close();
            }
            catch (IOException e)
            {
                logger.warn("Failed to close update batch index: tableId={}, indexId={}", tableId, indexId, e);
            }
        }
    }

    /** Close all long-lived tag-index handles owned by this IndexServer service. */
    public synchronized void close()
    {
        for (Map.Entry<TagIndexKey, PixelsTagIndex> entry : tagIndexes.entrySet())
        {
            try
            {
                entry.getValue().close();
            }
            catch (IOException e)
            {
                logger.warn("Failed to close tag index: tableId={}, indexId={}",
                        entry.getKey().tableId, entry.getKey().indexId, e);
            }
        }
        tagIndexes.clear();
        for (Map.Entry<TagIndexKey, PixelsUpdateBatchIndex> entry : updateBatchIndexes.entrySet())
        {
            try
            {
                entry.getValue().close();
            }
            catch (IOException e)
            {
                logger.warn("Failed to close update batch index: tableId={}, indexId={}",
                        entry.getKey().tableId, entry.getKey().indexId, e);
            }
        }
        updateBatchIndexes.clear();
    }

    private static final class TagIndexKey
    {
        private final long tableId;
        private final long indexId;

        private TagIndexKey(long tableId, long indexId)
        {
            this.tableId = tableId;
            this.indexId = indexId;
        }

        @Override
        public boolean equals(Object other)
        {
            if (!(other instanceof TagIndexKey))
            {
                return false;
            }
            TagIndexKey key = (TagIndexKey) other;
            return tableId == key.tableId && indexId == key.indexId;
        }

        @Override
        public int hashCode()
        {
            return 31 * Long.hashCode(tableId) + Long.hashCode(indexId);
        }
    }

    @Override
    public void allocateRowIdBatch(IndexProto.AllocateRowIdBatchRequest request,
                                   StreamObserver<IndexProto.AllocateRowIdBatchResponse> responseObserver)
    {
        long tableId = request.getTableId();
        int numRowIds = request.getNumRowIds();
        IndexProto.RowIdBatch rowIdBatch = null;
        IndexProto.AllocateRowIdBatchResponse.Builder response = IndexProto.AllocateRowIdBatchResponse.newBuilder();
        try
        {
            rowIdBatch = MainIndexFactory.Instance().getMainIndex(tableId).allocateRowIdBatch(tableId, numRowIds);
        } catch (RowIdException | MainIndexException e)
        {
            logger.error("Failed to allocate row ids", e);
            response.setErrorCode(ErrorCode.INDEX_GET_ROW_ID_FAIL);
        }
        if(rowIdBatch != null)
        {
            response.setErrorCode(ErrorCode.SUCCESS).setRowIdBatch(rowIdBatch);
        }
        responseObserver.onNext(response.build());
        responseObserver.onCompleted();
    }

    @Override
    public void lookupUniqueIndex(IndexProto.LookupUniqueIndexRequest request,
                                  StreamObserver<IndexProto.LookupUniqueIndexResponse> responseObserver)
    {
        IndexProto.IndexKey key = request.getIndexKey();
        IndexProto.LookupUniqueIndexResponse.Builder builder = IndexProto.LookupUniqueIndexResponse.newBuilder();
        try
        {
            long tableId = key.getTableId();
            long indexId = key.getIndexId();
            MainIndex mainIndex = MainIndexFactory.Instance().getMainIndex(tableId);
            IndexOption indexOption = new IndexOption(request.getIndexOption());
            SinglePointIndex singlePointIndex = SinglePointIndexFactory.Instance().getSinglePointIndex(tableId, indexId, indexOption);
            long rowId = singlePointIndex.getUniqueRowId(key);
            if(rowId >= 0)
            {
                IndexProto.RowLocation rowLocation = mainIndex.getLocation(rowId);

                if (rowLocation != null)
                {
                    builder.setErrorCode(ErrorCode.SUCCESS).setRowLocation(rowLocation);
                }
                else
                {
                    builder.setErrorCode(ErrorCode.INDEX_GET_ROW_LOCATION_FAIL);
                }
            }
            else
            {
                builder.setErrorCode(ErrorCode.INDEX_ENTRY_NOT_FOUND);
            }
        }
        catch (SinglePointIndexException | MainIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_GET_ROW_ID_FAIL);
        }
        responseObserver.onNext(builder.build());
        responseObserver.onCompleted();
    }

    @Override
    public void lookupNonUniqueIndex(IndexProto.LookupNonUniqueIndexRequest request,
                                     StreamObserver<IndexProto.LookupNonUniqueIndexResponse> responseObserver)
    {
        IndexProto.IndexKey key = request.getIndexKey();
        IndexProto.LookupNonUniqueIndexResponse.Builder builder = IndexProto.LookupNonUniqueIndexResponse.newBuilder();
        try
        {
            long tableId = key.getTableId();
            long indexId = key.getIndexId();
            MainIndex mainIndex = MainIndexFactory.Instance().getMainIndex(tableId);
            IndexOption indexOption = new IndexOption(request.getIndexOption());
            SinglePointIndex singlePointIndex = SinglePointIndexFactory.Instance().getSinglePointIndex(tableId, indexId, indexOption);
            List<Long> rowIds = singlePointIndex.getRowIds(key);
            List<IndexProto.RowLocation> rowLocations = new ArrayList<>();
            if(!rowIds.isEmpty())
            {
                builder.setErrorCode(ErrorCode.SUCCESS);
                for (long rowId : rowIds)
                {
                    IndexProto.RowLocation rowLocation = mainIndex.getLocation(rowId);
                    if (rowLocation != null)
                    {
                        rowLocations.add(rowLocation);
                    }
                    else
                    {
                        rowLocations.clear();
                        builder.setErrorCode(ErrorCode.INDEX_GET_ROW_LOCATION_FAIL);
                        break;
                    }
                }
                builder.addAllRowLocations(rowLocations);
            }
            else
            {
                builder.setErrorCode(ErrorCode.INDEX_ENTRY_NOT_FOUND);
            }
        }
        catch (SinglePointIndexException | MainIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_GET_ROW_ID_FAIL);
        }
        responseObserver.onNext(builder.build());
        responseObserver.onCompleted();
    }

    @Override
    public void putPrimaryIndexEntry(IndexProto.PutPrimaryIndexEntryRequest request,
                              StreamObserver<IndexProto.PutPrimaryIndexEntryResponse> responseObserver)
    {
        IndexProto.PrimaryIndexEntry entry = request.getIndexEntry();
        IndexProto.PutPrimaryIndexEntryResponse.Builder builder = IndexProto.PutPrimaryIndexEntryResponse.newBuilder();
        try
        {
            IndexProto.IndexKey key = entry.getIndexKey();
            long tableId = key.getTableId();
            long indexId = key.getIndexId();
            MainIndex mainIndex = MainIndexFactory.Instance().getMainIndex(tableId);
            IndexOption indexOption = new IndexOption(request.getIndexOption());
            SinglePointIndex singlePointIndex = SinglePointIndexFactory.Instance().getSinglePointIndex(tableId, indexId, indexOption);
            boolean success = singlePointIndex.putEntry(entry.getIndexKey(), entry.getRowId());
            if (success)
            {
                builder.setErrorCode(ErrorCode.SUCCESS);
            }
            else
            {
                builder.setErrorCode(ErrorCode.INDEX_PUT_SINGLE_POINT_INDEX_FAIL);
            }
            success = mainIndex.putEntry(entry.getRowId(), entry.getRowLocation());
            if (success)
            {
                builder.setErrorCode(ErrorCode.SUCCESS);
            }
            else
            {
                builder.setErrorCode(ErrorCode.INDEX_PUT_MAIN_INDEX_FAIL);
            }
        }
        catch (MainIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_PUT_MAIN_INDEX_FAIL);
        }
        catch (SinglePointIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_PUT_SINGLE_POINT_INDEX_FAIL);
        }
        responseObserver.onNext(builder.build());
        responseObserver.onCompleted();
    }

    @Override
    public void putPrimaryIndexEntries(IndexProto.PutPrimaryIndexEntriesRequest request,
                                       StreamObserver<IndexProto.PutPrimaryIndexEntriesResponse> responseObserver)
    {
        List<IndexProto.PrimaryIndexEntry> entries = request.getIndexEntriesList();
        IndexProto.PutPrimaryIndexEntriesResponse.Builder builder = IndexProto.PutPrimaryIndexEntriesResponse.newBuilder();
        try
        {
            long totalStartNanos = System.nanoTime();
            long tableId = request.getTableId();
            long indexId = request.getIndexId();
            IndexOption indexOption = new IndexOption(request.getIndexOption());
            if (indexOption.getVNodeId() < 0)
            {
                long primaryStartNanos = System.nanoTime();
                putGroupedPrimaryEntries(tableId, indexId, entries);
                long primaryNanos = System.nanoTime() - primaryStartNanos;
                long mainIndexInitStartNanos = System.nanoTime();
                MainIndex mainIndex = MainIndexFactory.Instance().getMainIndex(tableId);
                long mainIndexInitNanos = System.nanoTime() - mainIndexInitStartNanos;
                long mainIndexStartNanos = System.nanoTime();
                boolean mainSuccess = GROUPED_PRIMARY_NEW_MAIN_INDEX
                        ? mainIndex.putNewEntriesAndCheck(entries)
                        : mainIndex.putEntriesAndCheck(entries);
                if (!mainSuccess)
                {
                    throw new MainIndexException("Failed to put entry into main index");
                }
                long mainIndexNanos = System.nanoTime() - mainIndexStartNanos;
                builder.setErrorCode(ErrorCode.SUCCESS);
                logger.info("[PIXELS_PRIMARY_INDEX_GROUPED_METRIC] table_id={} index_id={} entries={} grouped_threads={} primary_ms={} main_index_init_ms={} main_index_ms={} total_ms={}",
                        tableId,
                        indexId,
                        entries.size(),
                        GROUPED_PRIMARY_WRITE_THREADS,
                        primaryNanos / 1_000_000.0,
                        mainIndexInitNanos / 1_000_000.0,
                        mainIndexNanos / 1_000_000.0,
                        (System.nanoTime() - totalStartNanos) / 1_000_000.0);
                responseObserver.onNext(builder.build());
                responseObserver.onCompleted();
                return;
            }
            long singlePointInitStartNanos = System.nanoTime();
            SinglePointIndex singlePointIndex = SinglePointIndexFactory.Instance().getSinglePointIndex(tableId, indexId, indexOption);
            long singlePointInitNanos = System.nanoTime() - singlePointInitStartNanos;
            long singlePointStartNanos = System.nanoTime();
            boolean success = singlePointIndex.putPrimaryEntries(entries);
            long singlePointNanos = System.nanoTime() - singlePointStartNanos;
            if (success)
            {
                builder.setErrorCode(ErrorCode.SUCCESS);
            }
            else
            {
                builder.setErrorCode(ErrorCode.INDEX_PUT_SINGLE_POINT_INDEX_FAIL);
            }

            long mainIndexInitStartNanos = System.nanoTime();
            MainIndex mainIndex = MainIndexFactory.Instance().getMainIndex(tableId);
            long mainIndexInitNanos = System.nanoTime() - mainIndexInitStartNanos;
            long mainIndexStartNanos = System.nanoTime();
            for (Boolean mainSuccess : mainIndex.putEntries(entries))
            {
                if(!mainSuccess)
                {
                    throw new MainIndexException("Failed to put entry into main index");
                }
            }
            logger.info("[PIXELS_PRIMARY_INDEX_METRIC] table_id={} index_id={} vnode={} file_id={} entries={} single_point_init_ms={} single_point_ms={} main_index_init_ms={} main_index_ms={} total_ms={}",
                    tableId,
                    indexId,
                    indexOption.getVNodeId(),
                    entries.isEmpty() ? -1L : entries.get(0).getRowLocation().getFileId(),
                    entries.size(),
                    singlePointInitNanos / 1_000_000.0,
                    singlePointNanos / 1_000_000.0,
                    mainIndexInitNanos / 1_000_000.0,
                    (System.nanoTime() - mainIndexStartNanos) / 1_000_000.0,
                    (System.nanoTime() - totalStartNanos) / 1_000_000.0);
        }
        catch (MainIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_PUT_MAIN_INDEX_FAIL);
        }
        catch (SinglePointIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_PUT_SINGLE_POINT_INDEX_FAIL);
        }
        responseObserver.onNext(builder.build());
        responseObserver.onCompleted();
    }

    private void putGroupedPrimaryEntries(long tableId, long indexId,
            List<IndexProto.PrimaryIndexEntry> entries) throws SinglePointIndexException
    {
        Map<Integer, List<IndexProto.PrimaryIndexEntry>> entriesByBucket = new HashMap<>();
        for (IndexProto.PrimaryIndexEntry entry : entries)
        {
            int bucketId = IndexUtils.getBucketIdFromByteBuffer(entry.getIndexKey().getKey());
            entriesByBucket.computeIfAbsent(bucketId, ignored -> new ArrayList<>()).add(entry);
        }
        try
        {
            RocksDBFactory.preCreateColumnFamilies(tableId, indexId, entriesByBucket.keySet());
        }
        catch (RocksDBException e)
        {
            throw new SinglePointIndexException("Failed to pre-create primary index column families", e);
        }
        List<Future<Boolean>> futures = new ArrayList<>(entriesByBucket.size());
        for (Map.Entry<Integer, List<IndexProto.PrimaryIndexEntry>> bucket : entriesByBucket.entrySet())
        {
            futures.add(groupedPrimaryWriteExecutor.submit(() -> {
                SinglePointIndex singlePointIndex = SinglePointIndexFactory.Instance().getSinglePointIndex(
                        tableId, indexId, IndexOption.builder().vNodeId(bucket.getKey()).build());
                return singlePointIndex.putPrimaryEntries(bucket.getValue());
            }));
        }
        try
        {
            for (Future<Boolean> future : futures)
            {
                if (!future.get())
                {
                    throw new SinglePointIndexException("Failed to put grouped primary index entries");
                }
            }
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
            throw new SinglePointIndexException("Interrupted while putting grouped primary index entries", e);
        }
        catch (ExecutionException e)
        {
            Throwable cause = e.getCause();
            if (cause instanceof SinglePointIndexException)
            {
                throw (SinglePointIndexException) cause;
            }
            throw new SinglePointIndexException("Failed to put grouped primary index entries", cause);
        }
    }

    @Override
    public void putSecondaryIndexEntry(IndexProto.PutSecondaryIndexEntryRequest request,
                                       StreamObserver<IndexProto.PutSecondaryIndexEntryResponse> responseObserver)
    {
        IndexProto.SecondaryIndexEntry entry = request.getIndexEntry();
        IndexProto.PutSecondaryIndexEntryResponse.Builder builder = IndexProto.PutSecondaryIndexEntryResponse.newBuilder();
        try
        {
            IndexProto.IndexKey key = entry.getIndexKey();
            long tableId = key.getTableId();
            long indexId = key.getIndexId();
            IndexOption indexOption = new IndexOption(request.getIndexOption());
            SinglePointIndex singlePointIndex = SinglePointIndexFactory.Instance().getSinglePointIndex(tableId, indexId, indexOption);
            boolean success = singlePointIndex.putEntry(entry.getIndexKey(), entry.getRowId());
            if (success)
            {
                builder.setErrorCode(ErrorCode.SUCCESS);
            }
            else
            {
                builder.setErrorCode(ErrorCode.INDEX_PUT_SINGLE_POINT_INDEX_FAIL);
            }
        }
        catch (SinglePointIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_PUT_SINGLE_POINT_INDEX_FAIL);
        }
        responseObserver.onNext(builder.build());
        responseObserver.onCompleted();
    }

    @Override
    public void putSecondaryIndexEntries(IndexProto.PutSecondaryIndexEntriesRequest request,
                                         StreamObserver<IndexProto.PutSecondaryIndexEntriesResponse> responseObserver)
    {
        List<IndexProto.SecondaryIndexEntry> entries = request.getIndexEntriesList();
        IndexProto.PutSecondaryIndexEntriesResponse.Builder builder = IndexProto.PutSecondaryIndexEntriesResponse.newBuilder();
        try
        {
            long tableId = request.getTableId();
            long indexId = request.getIndexId();
            IndexOption indexOption = new IndexOption(request.getIndexOption());
            SinglePointIndex singlePointIndex = SinglePointIndexFactory.Instance().getSinglePointIndex(tableId, indexId, indexOption);
            boolean success = singlePointIndex.putSecondaryEntries(entries);
            if (success)
            {
                builder.setErrorCode(ErrorCode.SUCCESS);
            }
            else
            {
                builder.setErrorCode(ErrorCode.INDEX_PUT_SINGLE_POINT_INDEX_FAIL);
            }
        }
        catch (SinglePointIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_PUT_SINGLE_POINT_INDEX_FAIL);
        }
        responseObserver.onNext(builder.build());
        responseObserver.onCompleted();
    }

    @Override
    public void deletePrimaryIndexEntry(IndexProto.DeletePrimaryIndexEntryRequest request,
                                 StreamObserver<IndexProto.DeletePrimaryIndexEntryResponse> responseObserver)
    {
        IndexProto.IndexKey key = request.getIndexKey();
        IndexProto.DeletePrimaryIndexEntryResponse.Builder builder = IndexProto.DeletePrimaryIndexEntryResponse.newBuilder();
        try
        {
            long tableId = key.getTableId();
            long indexId = key.getIndexId();
            MainIndex mainIndex = MainIndexFactory.Instance().getMainIndex(tableId);
                        IndexOption indexOption = new IndexOption(request.getIndexOption());
            SinglePointIndex singlePointIndex = SinglePointIndexFactory.Instance().getSinglePointIndex(tableId, indexId, indexOption);
            long rowId = singlePointIndex.deleteUniqueEntry(key);
            if (rowId > 0)
            {
                IndexProto.RowLocation location = mainIndex.getLocation(rowId);
                if (location != null)
                {
                    builder.setErrorCode(ErrorCode.SUCCESS).setRowLocation(location);
                }
                else
                {
                    builder.setErrorCode(ErrorCode.INDEX_GET_ROW_LOCATION_FAIL);
                }
            }
            else
            {
                builder.setErrorCode(ErrorCode.INDEX_ENTRY_NOT_FOUND);
            }
        }
        catch (MainIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_DELETE_MAIN_INDEX_FAIL);
        }
        catch (SinglePointIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_DELETE_SINGLE_POINT_INDEX_FAIL);
        }
        responseObserver.onNext(builder.build());
        responseObserver.onCompleted();
    }

    @Override
    public void deletePrimaryIndexEntries(IndexProto.DeletePrimaryIndexEntriesRequest request,
                                          StreamObserver<IndexProto.DeletePrimaryIndexEntriesResponse> responseObserver)
    {
        List<IndexProto.IndexKey> keys = request.getIndexKeysList();
        IndexProto.DeletePrimaryIndexEntriesResponse.Builder builder = IndexProto.DeletePrimaryIndexEntriesResponse.newBuilder();
        try
        {
            long tableId = request.getTableId();
            long indexId = request.getIndexId();
            MainIndex mainIndex = MainIndexFactory.Instance().getMainIndex(tableId);
            IndexOption indexOption = new IndexOption(request.getIndexOption());
            SinglePointIndex singlePointIndex = SinglePointIndexFactory.Instance().getSinglePointIndex(tableId, indexId, indexOption);
            List<Long> rowIds = singlePointIndex.deleteEntries(keys);
            if (rowIds != null && !rowIds.isEmpty())
            {
                builder.setErrorCode(ErrorCode.SUCCESS);
                List<IndexProto.RowLocation> locations = mainIndex.getLocations(rowIds);
                if (locations == null || locations.isEmpty())
                {
                    builder.setErrorCode(ErrorCode.INDEX_GET_ROW_LOCATION_FAIL);
                }
                else
                {
                    builder.addAllRowLocations(locations);
                }
            }
            else
            {
                builder.setErrorCode(ErrorCode.INDEX_ENTRY_NOT_FOUND);
            }
        }
        catch (MainIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_GET_ROW_LOCATION_FAIL);
        }
        catch (SinglePointIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_DELETE_SINGLE_POINT_INDEX_FAIL);
        }
        responseObserver.onNext(builder.build());
        responseObserver.onCompleted();
    }

    @Override
    public void deleteSecondaryIndexEntry(IndexProto.DeleteSecondaryIndexEntryRequest request,
                                 StreamObserver<IndexProto.DeleteSecondaryIndexEntryResponse> responseObserver)
    {
        IndexProto.IndexKey key = request.getIndexKey();
        IndexProto.DeleteSecondaryIndexEntryResponse.Builder builder = IndexProto.DeleteSecondaryIndexEntryResponse.newBuilder();
        try
        {
            long tableId = key.getTableId();
            long indexId = key.getIndexId();
            IndexOption indexOption = new IndexOption(request.getIndexOption());
            SinglePointIndex singlePointIndex = SinglePointIndexFactory.Instance().getSinglePointIndex(tableId, indexId, indexOption);
            List<Long> rowIds = singlePointIndex.deleteEntry(key);
            builder.setErrorCode(ErrorCode.SUCCESS).addAllRowIds(rowIds);
        }
        catch (SinglePointIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_DELETE_SINGLE_POINT_INDEX_FAIL);
        }
        responseObserver.onNext(builder.build());
        responseObserver.onCompleted();
    }

    @Override
    public void deleteSecondaryIndexEntries(IndexProto.DeleteSecondaryIndexEntriesRequest request,
                                   StreamObserver<IndexProto.DeleteSecondaryIndexEntriesResponse> responseObserver)
    {
        List<IndexProto.IndexKey> keys = request.getIndexKeysList();
        IndexProto.DeleteSecondaryIndexEntriesResponse.Builder builder = IndexProto.DeleteSecondaryIndexEntriesResponse.newBuilder();
        try
        {
            long tableId = request.getTableId();
            long indexId = request.getIndexId();
            IndexOption indexOption = new IndexOption(request.getIndexOption());
            SinglePointIndex singlePointIndex = SinglePointIndexFactory.Instance().getSinglePointIndex(tableId, indexId, indexOption);
            List<Long> rowIds = singlePointIndex.deleteEntries(keys);
            if (rowIds != null && !rowIds.isEmpty())
            {
                builder.setErrorCode(ErrorCode.SUCCESS).addAllRowIds(rowIds);
            }
            else
            {
                builder.setErrorCode(ErrorCode.INDEX_ENTRY_NOT_FOUND);
            }
        }
        catch (SinglePointIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_DELETE_SINGLE_POINT_INDEX_FAIL);
        }
        responseObserver.onNext(builder.build());
        responseObserver.onCompleted();
    }

    @Override
    public void updatePrimaryIndexEntry(IndexProto.UpdatePrimaryIndexEntryRequest request,
                                        StreamObserver<IndexProto.UpdatePrimaryIndexEntryResponse> responseObserver)
    {
        IndexProto.PrimaryIndexEntry entry = request.getIndexEntry();
        IndexProto.UpdatePrimaryIndexEntryResponse.Builder builder = IndexProto.UpdatePrimaryIndexEntryResponse.newBuilder();
        try
        {
            IndexProto.IndexKey key = entry.getIndexKey();
            long tableId = key.getTableId();
            long indexId = key.getIndexId();
            MainIndex mainIndex = MainIndexFactory.Instance().getMainIndex(tableId);
            IndexOption indexOption = new IndexOption(request.getIndexOption());
            SinglePointIndex singlePointIndex = SinglePointIndexFactory.Instance().getSinglePointIndex(tableId, indexId, indexOption);
            long prevRowId = singlePointIndex.updatePrimaryEntry(entry.getIndexKey(), entry.getRowId());
            if (prevRowId > 0)
            {
                IndexProto.RowLocation prevLocation = mainIndex.getLocation(prevRowId);
                if (prevLocation != null)
                {
                    builder.setErrorCode(ErrorCode.SUCCESS).setPrevRowLocation(prevLocation);
                }
                else
                {
                    builder.setErrorCode(ErrorCode.INDEX_GET_ROW_LOCATION_FAIL);
                }
                if(!mainIndex.putEntry(entry.getRowId(), entry.getRowLocation()))
                {
                    throw new MainIndexException("Can't update main index, table id: " + tableId);
                }
            }
            else
            {
                builder.setErrorCode(ErrorCode.INDEX_ENTRY_NOT_FOUND);
            }
        }
        catch (MainIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_UPDATE_MAIN_INDEX_FAIL);
        }
        catch (SinglePointIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_UPDATE_SINGLE_POINT_INDEX_FAIL);
        }
        responseObserver.onNext(builder.build());
        responseObserver.onCompleted();
    }

    @Override
    public void updatePrimaryIndexEntries(IndexProto.UpdatePrimaryIndexEntriesRequest request,
                                          StreamObserver<IndexProto.UpdatePrimaryIndexEntriesResponse> responseObserver)
    {
        List<IndexProto.PrimaryIndexEntry> entries = request.getIndexEntriesList();
        IndexProto.UpdatePrimaryIndexEntriesResponse.Builder builder = IndexProto.UpdatePrimaryIndexEntriesResponse.newBuilder();
        try
        {
            long tableId = request.getTableId();
            long indexId = request.getIndexId();
            MainIndex mainIndex = MainIndexFactory.Instance().getMainIndex(tableId);
            IndexOption indexOption = new IndexOption(request.getIndexOption());
            SinglePointIndex singlePointIndex = SinglePointIndexFactory.Instance().getSinglePointIndex(tableId, indexId, indexOption);
            List<Long> prevRowIds = singlePointIndex.updatePrimaryEntries(entries);
            if (prevRowIds != null && !prevRowIds.isEmpty())
            {
                builder.setErrorCode(ErrorCode.SUCCESS);
                List<IndexProto.RowLocation> prevRowLocations = mainIndex.getLocations(prevRowIds);
                if (prevRowLocations == null || prevRowLocations.isEmpty())
                {
                    builder.setErrorCode(ErrorCode.INDEX_GET_ROW_LOCATION_FAIL);
                }
                else
                {
                    builder.addAllPrevRowLocations(prevRowLocations);
                }
            }
            else
            {
                builder.setErrorCode(ErrorCode.INDEX_ENTRY_NOT_FOUND);
            }

            for (Boolean mainSuccess : mainIndex.putEntries(entries))
            {
                if(!mainSuccess)
                {
                    throw new MainIndexException("Failed to put entry into main index");
                }
            }

        }
        catch (MainIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_UPDATE_MAIN_INDEX_FAIL);
        }
        catch (SinglePointIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_UPDATE_SINGLE_POINT_INDEX_FAIL);
        }
        responseObserver.onNext(builder.build());
        responseObserver.onCompleted();
    }

    @Override
    public void updateSecondaryIndexEntry(IndexProto.UpdateSecondaryIndexEntryRequest request,
                                          StreamObserver<IndexProto.UpdateSecondaryIndexEntryResponse> responseObserver)
    {
        IndexProto.SecondaryIndexEntry entry = request.getIndexEntry();
        IndexProto.UpdateSecondaryIndexEntryResponse.Builder builder = IndexProto.UpdateSecondaryIndexEntryResponse.newBuilder();
        try
        {
            IndexProto.IndexKey key = entry.getIndexKey();
            long tableId = key.getTableId();
            long indexId = key.getIndexId();
            IndexOption indexOption = new IndexOption(request.getIndexOption());
            SinglePointIndex singlePointIndex = SinglePointIndexFactory.Instance().getSinglePointIndex(tableId, indexId, indexOption);
            List<Long> rowIds = singlePointIndex.updateSecondaryEntry(entry.getIndexKey(), entry.getRowId());
            builder.setErrorCode(ErrorCode.SUCCESS).addAllPrevRowIds(rowIds);
        }
        catch (SinglePointIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_UPDATE_SINGLE_POINT_INDEX_FAIL);
        }
        responseObserver.onNext(builder.build());
        responseObserver.onCompleted();
    }

    @Override
    public void updateSecondaryIndexEntries(IndexProto.UpdateSecondaryIndexEntriesRequest request,
                                            StreamObserver<IndexProto.UpdateSecondaryIndexEntriesResponse> responseObserver)
    {
        List<IndexProto.SecondaryIndexEntry> entries = request.getIndexEntriesList();
        IndexProto.UpdateSecondaryIndexEntriesResponse.Builder builder = IndexProto.UpdateSecondaryIndexEntriesResponse.newBuilder();
        try
        {
            long tableId = request.getTableId();
            long indexId = request.getIndexId();
            IndexOption indexOption = new IndexOption(request.getIndexOption());
            SinglePointIndex singlePointIndex = SinglePointIndexFactory.Instance().getSinglePointIndex(tableId, indexId, indexOption);
            List<Long> rowIds = singlePointIndex.updateSecondaryEntries(entries);
            if (rowIds != null && !rowIds.isEmpty())
            {
                builder.setErrorCode(ErrorCode.SUCCESS).addAllPrevRowIds(rowIds);
            }
            else
            {
                builder.setErrorCode(ErrorCode.INDEX_ENTRY_NOT_FOUND);
            }
        }
        catch (SinglePointIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_UPDATE_SINGLE_POINT_INDEX_FAIL);
        }
        responseObserver.onNext(builder.build());
        responseObserver.onCompleted();
    }

    @Override
    public void purgeIndexEntries(IndexProto.PurgeIndexEntriesRequest request,
                                  StreamObserver<IndexProto.PurgeIndexEntriesResponse> responseObserver)
    {
        List<IndexProto.IndexKey> keys = request.getIndexKeysList();
        IndexProto.PurgeIndexEntriesResponse.Builder builder = IndexProto.PurgeIndexEntriesResponse.newBuilder();
        try
        {
            long tableId = request.getTableId();
            long indexId = request.getIndexId();
            boolean isPrimary = request.getIsPrimary();
            IndexOption indexOption = new IndexOption(request.getIndexOption());
            SinglePointIndex singlePointIndex = SinglePointIndexFactory.Instance().getSinglePointIndex(tableId, indexId, indexOption);
            List<Long> rowIds = singlePointIndex.purgeEntries(keys);
            if (rowIds != null && !rowIds.isEmpty())
            {
                if(isPrimary)
                {
                    MainIndex mainIndex = MainIndexFactory.Instance().getMainIndex(tableId);
                    int last = rowIds.size() - 1;
                    IndexProto.RowLocation rowLocationFirst = mainIndex.getLocation(rowIds.get(0));
                    IndexProto.RowLocation rowLocationLast = mainIndex.getLocation(rowIds.get(last));
                    // delete mainIndex
                    RowIdRange rowIdRange = new RowIdRange(
                            rowIds.get(0), rowIds.get(last),
                            rowLocationFirst.getFileId(),
                            rowLocationFirst.getRgId(),
                            rowLocationFirst.getRgRowOffset(),
                            rowLocationLast.getRgRowOffset());
                    if (mainIndex.hasCache())
                    {
                        mainIndex.flushCache(rowLocationFirst.getFileId());
                    }
                    mainIndex.deleteRowIdRange(rowIdRange);
                }
                else
                {
                    builder.setErrorCode(ErrorCode.SUCCESS);
                }
            }
            else
            {
                builder.setErrorCode(ErrorCode.INDEX_ENTRY_NOT_FOUND);
            }
        }
        catch(MainIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_PURGE_MAIN_INDEX_FAIL);
        }
        catch (SinglePointIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_PURGE_SINGLE_POINT_FAIL);
        }
        responseObserver.onNext(builder.build());
        responseObserver.onCompleted();
    }

    @Override
    public void flushIndexEntriesOfFile(IndexProto.FlushIndexEntriesOfFileRequest request,
                                        StreamObserver<IndexProto.FlushIndexEntriesOfFileResponse> responseObserver)
    {
        IndexProto.FlushIndexEntriesOfFileResponse.Builder builder = IndexProto.FlushIndexEntriesOfFileResponse.newBuilder();
        try
        {
            long tableId = request.getTableId();
            long fileId = request.getFileId();
            if (request.getIsPrimary())
            {
                MainIndex mainIndex = MainIndexFactory.Instance().getMainIndex(tableId);
                if (mainIndex != null)
                {
                    mainIndex.flushCache(fileId);
                    builder.setErrorCode(ErrorCode.SUCCESS);
                }
                else
                {
                    builder.setErrorCode(ErrorCode.INDEX_FLUSH_MAIN_INDEX_FAIL);
                }
            }
            else
            {
                builder.setErrorCode(ErrorCode.SUCCESS);
            }
        }
        catch (MainIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_FLUSH_MAIN_INDEX_FAIL);
        }
        responseObserver.onNext(builder.build());
        responseObserver.onCompleted();
    }

    @Override
    public void openIndex(IndexProto.OpenIndexRequest request,
                          StreamObserver<IndexProto.OpenIndexResponse> responseObserver)
    {
        IndexProto.OpenIndexResponse.Builder builder = IndexProto.OpenIndexResponse.newBuilder();
        try
        {
            long tableId = request.getTableId();
            long indexId = request.getIndexId();
            IndexOption indexOption = new IndexOption(request.getIndexOption());
            SinglePointIndex singlePointIndex = SinglePointIndexFactory.Instance().getSinglePointIndex(tableId, indexId, indexOption);
            if (singlePointIndex != null)
            {
                if (request.getIsPrimary())
                {
                    MainIndex mainIndex = MainIndexFactory.Instance().getMainIndex(tableId);
                    if (mainIndex != null)
                    {
                        builder.setErrorCode(ErrorCode.SUCCESS);
                    }
                    else
                    {
                        builder.setErrorCode(ErrorCode.INDEX_OPEN_MAIN_INDEX_FAIL);
                    }
                }
                else
                {
                    builder.setErrorCode(ErrorCode.SUCCESS);
                }
            }
            else
            {
                builder.setErrorCode(ErrorCode.INDEX_OPEN_SINGLE_POINT_INDEX_FAIL);
            }

        }
        catch (MainIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_OPEN_MAIN_INDEX_FAIL);
        }
        catch (SinglePointIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_OPEN_SINGLE_POINT_INDEX_FAIL);
        }
        responseObserver.onNext(builder.build());
        responseObserver.onCompleted();
    }

    @Override
    public void closeIndex(IndexProto.CloseIndexRequest request,
                           StreamObserver<IndexProto.CloseIndexResponse> responseObserver)
    {
        IndexProto.CloseIndexResponse.Builder builder = IndexProto.CloseIndexResponse.newBuilder();
        try
        {
            long tableId = request.getTableId();
            long indexId = request.getIndexId();
            IndexOption indexOption = IndexOption.builder()
                    .build();
            SinglePointIndexFactory.Instance().closeIndex(tableId, indexId, false, indexOption);
            if (request.getIsPrimary())
            {
                MainIndexFactory.Instance().closeIndex(tableId, false);
            }
            closeTagIndex(tableId, indexId);
            closeUpdateBatchIndex(tableId, indexId);
            builder.setErrorCode(ErrorCode.SUCCESS);
        }
        catch (MainIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_CLOSE_MAIN_INDEX_FAIL);
        }
        catch (SinglePointIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_CLOSE_SINGLE_POINT_INDEX_FAIL);
        }
        responseObserver.onNext(builder.build());
        responseObserver.onCompleted();
    }

    @Override
    public void removeIndex(IndexProto.RemoveIndexRequest request,
                            StreamObserver<IndexProto.RemoveIndexResponse> responseObserver)
    {
        IndexProto.RemoveIndexResponse.Builder builder = IndexProto.RemoveIndexResponse.newBuilder();
        try
        {
            long tableId = request.getTableId();
            long indexId = request.getIndexId();
            IndexOption indexOption = IndexOption.builder().build();
            SinglePointIndexFactory.Instance().closeIndex(tableId, indexId, true, indexOption);
            if (request.getIsPrimary())
            {
                MainIndexFactory.Instance().closeIndex(tableId, true);
            }
            closeTagIndex(tableId, indexId);
            closeUpdateBatchIndex(tableId, indexId);
            builder.setErrorCode(ErrorCode.SUCCESS);
        }
        catch (MainIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_REMOVE_MAIN_INDEX_FAIL);
        }
        catch (SinglePointIndexException e)
        {
            builder.setErrorCode(ErrorCode.INDEX_REMOVE_SINGLE_POINT_INDEX_FAIL);
        }
        responseObserver.onNext(builder.build());
        responseObserver.onCompleted();
    }

    @Override
    public void appendTagIndexEntries(IndexProto.AppendTagIndexEntriesRequest request,
                                      StreamObserver<IndexProto.AppendTagIndexEntriesResponse> responseObserver)
    {
        IndexProto.AppendTagIndexEntriesResponse.Builder builder =
                IndexProto.AppendTagIndexEntriesResponse.newBuilder();
        long start = System.nanoTime();
        long decodeStart = 0L;
        long decodeNanos = 0L;
        long storageStart = 0L;
        long storageNanos = 0L;
        long primaryKeyCount = request.getUpdatesList().stream()
                .mapToLong(IndexProto.TagIndexUpdate::getPrimaryKeysCount)
                .sum();
        try
        {
            PixelsTagIndex tagIndex = getTagIndex(request.getTableId(), request.getIndexId());
            decodeStart = System.nanoTime();
            List<PixelsTagIndex.VersionedUpdate> updates = request.getUpdatesList().stream()
                    .map(update -> new PixelsTagIndex.VersionedUpdate(
                            TagIndexKeyCodec.encode(update.getColumnName(), update.getTag().toByteArray()),
                            update.getTransactionTimestamp(),
                            update.getPrimaryKeysList().stream()
                                    .map(com.google.protobuf.ByteString::toByteArray)
                                    .collect(Collectors.toList())))
                    .collect(Collectors.toList());
            decodeNanos = System.nanoTime() - decodeStart;
            logger.debug("append tag index entries: tableId={}, indexId={}, updates={}",
                    request.getTableId(), request.getIndexId(), updates.size());
            storageStart = System.nanoTime();
            tagIndex.appendBatch(updates);
            storageNanos = System.nanoTime() - storageStart;
            builder.setErrorCode(ErrorCode.SUCCESS);
        }
        catch (RocksDBException | SinglePointIndexException e)
        {
            logger.error("Failed to append tag index entries", e);
            builder.setErrorCode(ErrorCode.INDEX_PUT_SINGLE_POINT_INDEX_FAIL);
        }
        catch (RuntimeException e)
        {
            logger.error("Invalid tag index update request", e);
            builder.setErrorCode(ErrorCode.INDEX_PUT_SINGLE_POINT_INDEX_FAIL);
        }
        finally
        {
            logger.info("[PIXELS_TAG_INDEX_METRIC] tableId={}, indexId={}, updates={}, primaryKeys={}, " +
                            "requestBytes={}, decodeMs={}, storageMs={}, serviceMs={}",
                    request.getTableId(), request.getIndexId(), request.getUpdatesCount(), primaryKeyCount,
                    request.getSerializedSize(), decodeNanos / 1_000_000.0,
                    storageNanos / 1_000_000.0, (System.nanoTime() - start) / 1_000_000.0);
        }
        responseObserver.onNext(builder.build());
        responseObserver.onCompleted();
    }

    @Override
    public void appendSharedTagIndexEntries(IndexProto.AppendSharedTagIndexEntriesRequest request,
                                            StreamObserver<IndexProto.AppendTagIndexEntriesResponse> responseObserver)
    {
        IndexProto.AppendTagIndexEntriesResponse.Builder builder =
                IndexProto.AppendTagIndexEntriesResponse.newBuilder();
        long start = System.nanoTime();
        long decodeStart = 0L;
        long decodeNanos = 0L;
        long storageStart = 0L;
        long storageNanos = 0L;
        long primaryKeyCount = request.getUpdatesList().stream()
                .mapToLong(IndexProto.SharedTagIndexUpdate::getPrimaryKeysCount)
                .sum();
        long logicalUpdateCount = request.getUpdatesList().stream()
                .mapToLong(IndexProto.SharedTagIndexUpdate::getValuesCount)
                .sum();
        try
        {
            PixelsTagIndex tagIndex = getTagIndex(request.getTableId(), request.getIndexId());
            decodeStart = System.nanoTime();
            List<PixelsTagIndex.VersionedUpdate> updates = new ArrayList<>();
            for (IndexProto.SharedTagIndexUpdate sharedUpdate : request.getUpdatesList())
            {
                // Decode the shared key vector once and make it immutable before
                // creating one VersionedUpdate per changed tag column.  List.copyOf
                // then reuses this same list for each column instead of copying one
                // million references per column again.
                List<byte[]> primaryKeys = List.copyOf(sharedUpdate.getPrimaryKeysList().stream()
                        .map(com.google.protobuf.ByteString::toByteArray)
                        .collect(Collectors.toList()));
                // Shared UPDATE requests carry one key vector for multiple column
                // assignments. Validate it once so PixelsTagIndex does not build
                // the same per-column deduplication table repeatedly. Single-
                // column requests retain the original path and cost.
                boolean primaryKeysKnownUnique = sharedUpdate.getValuesCount() > 1 &&
                        (sharedUpdate.getPrimaryKeysAreUnique() ||
                                PixelsTagIndexCodec.areUnique(primaryKeys));
                for (IndexProto.SharedTagIndexValue value : sharedUpdate.getValuesList())
                {
                    updates.add(new PixelsTagIndex.VersionedUpdate(
                            TagIndexKeyCodec.encode(value.getColumnName(), value.getTag().toByteArray()),
                            sharedUpdate.getTransactionTimestamp(), primaryKeys,
                            primaryKeysKnownUnique));
                }
            }
            decodeNanos = System.nanoTime() - decodeStart;
            logger.debug("append shared tag index entries: tableId={}, indexId={}, " +
                            "sharedUpdates={}, logicalUpdates={}",
                    request.getTableId(), request.getIndexId(), request.getUpdatesCount(),
                    logicalUpdateCount);
            storageStart = System.nanoTime();
            tagIndex.appendBatch(updates);
            storageNanos = System.nanoTime() - storageStart;
            builder.setErrorCode(ErrorCode.SUCCESS);
        }
        catch (RocksDBException | SinglePointIndexException e)
        {
            logger.error("Failed to append shared tag index entries", e);
            builder.setErrorCode(ErrorCode.INDEX_PUT_SINGLE_POINT_INDEX_FAIL);
        }
        catch (RuntimeException e)
        {
            logger.error("Invalid shared tag index update request", e);
            builder.setErrorCode(ErrorCode.INDEX_PUT_SINGLE_POINT_INDEX_FAIL);
        }
        finally
        {
            logger.info("[PIXELS_TAG_INDEX_SHARED_METRIC] tableId={}, indexId={}, " +
                            "sharedUpdates={}, logicalUpdates={}, primaryKeys={}, requestBytes={}, " +
                            "decodeMs={}, storageMs={}, serviceMs={}",
                    request.getTableId(), request.getIndexId(), request.getUpdatesCount(),
                    logicalUpdateCount, primaryKeyCount, request.getSerializedSize(),
                    decodeNanos / 1_000_000.0, storageNanos / 1_000_000.0,
                    (System.nanoTime() - start) / 1_000_000.0);
        }
        responseObserver.onNext(builder.build());
        responseObserver.onCompleted();
    }

    @Override
    public void appendUpdateBatches(IndexProto.AppendUpdateBatchesRequest request,
                                    StreamObserver<IndexProto.AppendTagIndexEntriesResponse> responseObserver)
    {
        IndexProto.AppendTagIndexEntriesResponse.Builder builder =
                IndexProto.AppendTagIndexEntriesResponse.newBuilder();
        long start = System.nanoTime();
        try
        {
            PixelsUpdateBatchIndex updateBatchIndex =
                    getUpdateBatchIndex(request.getTableId(), request.getIndexId());
            updateBatchIndex.appendBatch(request.getBatchesList());
            builder.setErrorCode(ErrorCode.SUCCESS);
        }
        catch (RocksDBException | SinglePointIndexException e)
        {
            logger.error("Failed to append shared update batches", e);
            builder.setErrorCode(ErrorCode.INDEX_PUT_SINGLE_POINT_INDEX_FAIL);
        }
        catch (RuntimeException e)
        {
            logger.error("Invalid shared update batch request", e);
            builder.setErrorCode(ErrorCode.INDEX_PUT_SINGLE_POINT_INDEX_FAIL);
        }
        finally
        {
            logger.info("[PIXELS_UPDATE_BATCH_METRIC] tableId={}, indexId={}, batches={}, " +
                            "requestBytes={}, serviceMs={}", request.getTableId(), request.getIndexId(),
                    request.getBatchesCount(), request.getSerializedSize(),
                    (System.nanoTime() - start) / 1_000_000.0);
        }
        responseObserver.onNext(builder.build());
        responseObserver.onCompleted();
    }

    @Override
    public void streamUpdateBatches(IndexProto.ListUpdateBatchesRequest request,
                                    StreamObserver<IndexProto.UpdateBatch> responseObserver)
    {
        try
        {
            PixelsUpdateBatchIndex updateBatchIndex =
                    getUpdateBatchIndex(request.getTableId(), request.getIndexId());
            updateBatchIndex.forEach(responseObserver::onNext);
            responseObserver.onCompleted();
        }
        catch (RocksDBException | SinglePointIndexException e)
        {
            logger.error("Failed to stream shared update batches", e);
            responseObserver.onError(e);
        }
        catch (RuntimeException e)
        {
            logger.error("Invalid persisted shared update batch", e);
            responseObserver.onError(e);
        }
    }

    @Override
    public void getTagIndexEntries(IndexProto.GetTagIndexEntriesRequest request,
                                   StreamObserver<IndexProto.GetTagIndexEntriesResponse> responseObserver)
    {
        IndexProto.GetTagIndexEntriesResponse.Builder builder =
                IndexProto.GetTagIndexEntriesResponse.newBuilder();
        try
        {
            PixelsTagIndex tagIndex = getTagIndex(request.getTableId(), request.getIndexId());
            List<byte[]> primaryKeys = request.getPrefix()
                    ? tagIndex.getByTagPrefix(request.getColumnName(), request.getTag().toByteArray())
                    : tagIndex.get(request.getColumnName(), request.getTag().toByteArray());
            for (byte[] primaryKey : primaryKeys)
            {
                builder.addPrimaryKeys(com.google.protobuf.ByteString.copyFrom(primaryKey));
            }
            builder.setErrorCode(ErrorCode.SUCCESS);
        }
        catch (RocksDBException | SinglePointIndexException e)
        {
            logger.error("Failed to get tag index entries", e);
            builder.setErrorCode(ErrorCode.INDEX_GET_ROW_ID_FAIL);
        }
        responseObserver.onNext(builder.build());
        responseObserver.onCompleted();
    }

    @Override
    public void listTagIndexEntries(IndexProto.ListTagIndexEntriesRequest request,
                                    StreamObserver<IndexProto.ListTagIndexEntriesResponse> responseObserver)
    {
        IndexProto.ListTagIndexEntriesResponse.Builder builder =
                IndexProto.ListTagIndexEntriesResponse.newBuilder();
        try
        {
            PixelsTagIndex tagIndex = getTagIndex(request.getTableId(), request.getIndexId());
            for (PixelsTagIndex.Entry entry : tagIndex.entries())
            {
                IndexProto.TagIndexEntry.Builder tagEntry = IndexProto.TagIndexEntry.newBuilder()
                        .setTag(com.google.protobuf.ByteString.copyFrom(TagIndexKeyCodec.tag(entry.tag())))
                        .setColumnName(TagIndexKeyCodec.columnName(entry.tag()));
                for (byte[] primaryKey : entry.primaryKeys())
                {
                    tagEntry.addPrimaryKeys(com.google.protobuf.ByteString.copyFrom(primaryKey));
                }
                builder.addEntries(tagEntry.build());
            }
            builder.setErrorCode(ErrorCode.SUCCESS);
        }
        catch (RocksDBException | SinglePointIndexException e)
        {
            logger.error("Failed to list tag index entries", e);
            builder.setErrorCode(ErrorCode.INDEX_GET_ROW_ID_FAIL);
        }
        responseObserver.onNext(builder.build());
        responseObserver.onCompleted();
    }

    @Override
    public void streamTagIndexEntries(IndexProto.ListTagIndexEntriesRequest request,
                                      StreamObserver<IndexProto.TagIndexEntryChunk> responseObserver)
    {
        try
        {
            PixelsTagIndex tagIndex = getTagIndex(request.getTableId(), request.getIndexId());
            tagIndex.forEachLatestEntryChunk((columnName, tag, primaryKeys, endOfEntry) -> {
                IndexProto.TagIndexEntryChunk.Builder chunk = IndexProto.TagIndexEntryChunk.newBuilder()
                        .setErrorCode(ErrorCode.SUCCESS)
                        .setTag(com.google.protobuf.ByteString.copyFrom(tag))
                        .setColumnName(columnName)
                        .setEndOfEntry(endOfEntry);
                for (byte[] primaryKey : primaryKeys)
                {
                    chunk.addPrimaryKeys(com.google.protobuf.ByteString.copyFrom(primaryKey));
                }
                responseObserver.onNext(chunk.build());
            });
        }
        catch (RocksDBException | SinglePointIndexException e)
        {
            logger.error("Failed to stream tag index entries", e);
            responseObserver.onNext(IndexProto.TagIndexEntryChunk.newBuilder()
                    .setErrorCode(ErrorCode.INDEX_GET_ROW_ID_FAIL)
                    .setEndOfEntry(true)
                    .build());
        }
        responseObserver.onCompleted();
    }

    @Override
    public void resolvePrimaryEntries(IndexProto.ResolvePrimaryEntriesRequest request,
                                      StreamObserver<IndexProto.ResolvePrimaryEntriesResponse> responseObserver)
    {
        IndexProto.ResolvePrimaryEntriesResponse.Builder builder =
                IndexProto.ResolvePrimaryEntriesResponse.newBuilder();
        long start = System.nanoTime();
        long bucketBuildNanos = 0L;
        long singlePointLookupNanos = 0L;
        long locationResponseNanos = 0L;
        int resolvedCount = 0;
        try
        {
            boolean failed = false;
            MainIndex mainIndex = MainIndexFactory.Instance().getMainIndex(request.getTableId());
            Map<Integer, SinglePointIndex> singlePointIndexes = new HashMap<>();
            Map<Integer, List<IndexProto.IndexKey>> keysByBucket = new HashMap<>();
            Map<Integer, List<Integer>> positionsByBucket = new HashMap<>();
            long bucketBuildStart = System.nanoTime();
            for (int keyPosition = 0; keyPosition < request.getIndexKeysCount(); keyPosition++)
            {
                IndexProto.IndexKey key = request.getIndexKeys(keyPosition);
                int bucketId = IndexUtils.getBucketIdFromByteBuffer(key.getKey());
                keysByBucket.computeIfAbsent(bucketId, ignored -> new ArrayList<>()).add(key);
                positionsByBucket.computeIfAbsent(bucketId, ignored -> new ArrayList<>()).add(keyPosition);
                singlePointIndexes.computeIfAbsent(bucketId, ignored -> {
                    try
                    {
                        return SinglePointIndexFactory.Instance().getSinglePointIndex(
                                request.getTableId(), request.getIndexId(),
                                IndexOption.builder().vNodeId(bucketId).build());
                    }
                    catch (SinglePointIndexException e)
                    {
                        throw new IndexLookupRuntimeException(e);
                    }
                });
            }
            bucketBuildNanos = System.nanoTime() - bucketBuildStart;
            long[] resolvedRowIds = new long[request.getIndexKeysCount()];
            Arrays.fill(resolvedRowIds, -1L);
            long singlePointStart = System.nanoTime();
            for (Map.Entry<Integer, List<IndexProto.IndexKey>> bucket : keysByBucket.entrySet())
            {
                List<Long> rowIds = singlePointIndexes.get(bucket.getKey()).getUniqueRowIds(bucket.getValue());
                List<Integer> positions = positionsByBucket.get(bucket.getKey());
                if (rowIds.size() != positions.size())
                {
                    throw new SinglePointIndexException("batch unique lookup returned " +
                            rowIds.size() + " rows for " + positions.size() + " keys");
                }
                for (int i = 0; i < rowIds.size(); i++)
                {
                    resolvedRowIds[positions.get(i)] = rowIds.get(i);
                }
            }
            singlePointLookupNanos = System.nanoTime() - singlePointStart;
            long locationResponseStart = System.nanoTime();
            if (!request.getIgnoreMissing())
            {
                // COMPACT resolves a complete batch and requires every key to
                // exist.  Resolve row ids first, then use the MainIndex batch
                // API so the cache/db read locks are acquired once per batch
                // instead of once per row.
                List<Long> rowIds = new ArrayList<>(request.getIndexKeysCount());
                for (int keyPosition = 0; keyPosition < request.getIndexKeysCount(); keyPosition++)
                {
                    long rowId = resolvedRowIds[keyPosition];
                    if (rowId < 0)
                    {
                        builder.setErrorCode(ErrorCode.INDEX_ENTRY_NOT_FOUND);
                        failed = true;
                        break;
                    }
                    rowIds.add(rowId);
                }
                if (!failed)
                {
                    List<IndexProto.RowLocation> locations = mainIndex.getLocations(rowIds);
                    if (locations.size() != rowIds.size())
                    {
                        builder.setErrorCode(ErrorCode.INDEX_GET_ROW_LOCATION_FAIL);
                        failed = true;
                    }
                    else
                    {
                        for (int keyPosition = 0; keyPosition < request.getIndexKeysCount(); keyPosition++)
                        {
                            builder.addEntries(IndexProto.ResolvePrimaryEntry.newBuilder()
                                    .setIndexKey(request.getIndexKeys(keyPosition))
                                    .setRowId(rowIds.get(keyPosition))
                                    .setRowLocation(locations.get(keyPosition))
                                    .build());
                            resolvedCount++;
                        }
                    }
                }
            }
            else
            {
                // Preserve the ignore-missing response contract: missing row
                // ids are omitted, while resolvable entries retain request
                // order and are returned with their matching keys.
                for (int keyPosition = 0; keyPosition < request.getIndexKeysCount(); keyPosition++)
                {
                    IndexProto.IndexKey key = request.getIndexKeys(keyPosition);
                    long rowId = resolvedRowIds[keyPosition];
                    if (rowId < 0)
                    {
                        continue;
                    }
                    IndexProto.RowLocation location = mainIndex.getLocation(rowId);
                    if (location == null)
                    {
                        continue;
                    }
                    builder.addEntries(IndexProto.ResolvePrimaryEntry.newBuilder()
                            .setIndexKey(key)
                            .setRowId(rowId)
                            .setRowLocation(location)
                            .build());
                    resolvedCount++;
                }
            }
            locationResponseNanos = System.nanoTime() - locationResponseStart;
            if (!failed)
            {
                builder.setErrorCode(ErrorCode.SUCCESS);
            }
        }
        catch (SinglePointIndexException | MainIndexException | IndexLookupRuntimeException e)
        {
            logger.error("Failed to resolve primary entries", e);
            builder.setErrorCode(ErrorCode.INDEX_GET_ROW_ID_FAIL);
        }
        finally
        {
            logger.info("[PIXELS_PRIMARY_RESOLVE_METRIC] tableId={}, indexId={}, keys={}, resolved={}, " +
                            "bucketMs={}, singlePointMs={}, locationResponseMs={}, serviceMs={}",
                    request.getTableId(), request.getIndexId(), request.getIndexKeysCount(), resolvedCount,
                    bucketBuildNanos / 1_000_000.0, singlePointLookupNanos / 1_000_000.0,
                    locationResponseNanos / 1_000_000.0, (System.nanoTime() - start) / 1_000_000.0);
        }
        responseObserver.onNext(builder.build());
        responseObserver.onCompleted();
    }

    private static final class IndexLookupRuntimeException extends RuntimeException
    {
        private IndexLookupRuntimeException(SinglePointIndexException cause)
        {
            super(cause);
        }
    }

    @Override
    public void resolveRowLocations(IndexProto.ResolveRowLocationsRequest request,
                                    StreamObserver<IndexProto.ResolveRowLocationsResponse> responseObserver)
    {
        IndexProto.ResolveRowLocationsResponse.Builder builder =
                IndexProto.ResolveRowLocationsResponse.newBuilder();
        try
        {
            MainIndex mainIndex = MainIndexFactory.Instance().getMainIndex(request.getTableId());
            List<Long> rowIds = request.getRowIdsList();
            List<IndexProto.RowLocation> locations = mainIndex.getLocations(rowIds);
            if (locations.size() != rowIds.size())
            {
                throw new MainIndexException("one or more row ids have no main-index location");
            }
            for (int i = 0; i < rowIds.size(); i++)
            {
                builder.addLocations(IndexProto.RowIdLocation.newBuilder()
                        .setRowId(rowIds.get(i))
                        .setRowLocation(locations.get(i))
                        .build());
            }
            builder.setErrorCode(ErrorCode.SUCCESS);
        }
        catch (MainIndexException e)
        {
            logger.error("Failed to resolve row locations", e);
            builder.setErrorCode(ErrorCode.INDEX_GET_ROW_ID_FAIL);
        }
        responseObserver.onNext(builder.build());
        responseObserver.onCompleted();
    }
}
