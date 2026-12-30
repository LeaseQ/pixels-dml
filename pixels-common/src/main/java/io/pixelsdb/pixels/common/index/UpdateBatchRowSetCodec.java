/*
 * Copyright 2026 PixelsDB.
 *
 * This file is part of Pixels.
 */
package io.pixelsdb.pixels.common.index;

import io.pixelsdb.pixels.index.IndexProto;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;

import static java.util.Objects.requireNonNull;

/**
 * Canonical rowId encoding for the shared UPDATE batch contract.
 *
 * <p>The first implementation deliberately supports the two representations
 * needed by the exact UPDATE path: contiguous intervals and strictly sorted
 * delta-varints.  It rejects duplicates and unsorted input instead of silently
 * changing UPDATE semantics.  Bitmap and chunked encodings remain explicit
 * protocol values for the next 1M/10M representation experiments.</p>
 */
public final class UpdateBatchRowSetCodec
{
    private UpdateBatchRowSetCodec() {}

    public static IndexProto.RowSet encode(long rowSetId, List<Long> rowIds)
    {
        requireNonNull(rowIds, "rowIds is null");
        if (rowSetId <= 0)
        {
            throw new IllegalArgumentException("rowSetId must be positive");
        }
        if (rowIds.isEmpty())
        {
            return IndexProto.RowSet.newBuilder()
                    .setRowSetId(rowSetId)
                    .setEncoding(IndexProto.RowSetEncoding.ROW_SET_ENCODING_INTERVAL)
                    .setRowCount(0)
                    .setChecksumCrc32(checksum(new byte[0]))
                    .build();
        }

        long first = requireNonNegative(rowIds.get(0));
        long previous = first;
        boolean contiguous = true;
        for (int i = 1; i < rowIds.size(); i++)
        {
            long current = requireNonNegative(rowIds.get(i));
            if (current <= previous)
            {
                throw new IllegalArgumentException("rowIds must be strictly increasing");
            }
            contiguous &= current == previous + 1;
            previous = current;
        }

        if (contiguous)
        {
            return IndexProto.RowSet.newBuilder()
                    .setRowSetId(rowSetId)
                    .setEncoding(IndexProto.RowSetEncoding.ROW_SET_ENCODING_INTERVAL)
                    .setRowIdStart(first)
                    .setRowCount(rowIds.size())
                    .setChecksumCrc32(checksum(new byte[0]))
                    .build();
        }

        try
        {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            writeUnsignedVarLong(output, first);
            previous = first;
            for (int i = 1; i < rowIds.size(); i++)
            {
                long current = requireNonNegative(rowIds.get(i));
                writeUnsignedVarLong(output, current - previous);
                previous = current;
            }
            byte[] payload = output.toByteArray();
            return IndexProto.RowSet.newBuilder()
                    .setRowSetId(rowSetId)
                    .setEncoding(IndexProto.RowSetEncoding.ROW_SET_ENCODING_DELTA_VARINT)
                    .setRowIdStart(first)
                    .setRowCount(rowIds.size())
                    .setPayload(com.google.protobuf.ByteString.copyFrom(payload))
                    .setChecksumCrc32(checksum(payload))
                    .build();
        }
        catch (IOException e)
        {
            throw new IllegalStateException("failed to encode rowId delta-varints", e);
        }
    }

    public static List<Long> decode(IndexProto.RowSet rowSet)
    {
        requireNonNull(rowSet, "rowSet is null");
        if (rowSet.getRowCount() > Integer.MAX_VALUE)
        {
            throw new IllegalArgumentException("rowSet is too large for an in-memory decode");
        }
        byte[] payload = rowSet.getPayload().toByteArray();
        if (rowSet.getChecksumCrc32() != checksum(payload))
        {
            throw new IllegalArgumentException("rowSet checksum mismatch");
        }
        int count = (int) rowSet.getRowCount();
        List<Long> result = new ArrayList<>(count);
        if (count == 0)
        {
            if (rowSet.getEncoding() != IndexProto.RowSetEncoding.ROW_SET_ENCODING_INTERVAL ||
                    rowSet.getPayload().size() != 0)
            {
                throw new IllegalArgumentException("invalid empty interval rowSet");
            }
            return result;
        }

        switch (rowSet.getEncoding())
        {
            case ROW_SET_ENCODING_INTERVAL:
                long start = rowSet.getRowIdStart();
                for (int i = 0; i < count; i++)
                {
                    result.add(start + i);
                }
                return result;
            case ROW_SET_ENCODING_DELTA_VARINT:
                try
                {
                    ByteArrayInputStream input = new ByteArrayInputStream(payload);
                    long current = readUnsignedVarLong(input);
                    result.add(current);
                    for (int i = 1; i < count; i++)
                    {
                        long delta = readUnsignedVarLong(input);
                        if (delta <= 0 || current > Long.MAX_VALUE - delta)
                        {
                            throw new IllegalArgumentException("invalid rowId delta");
                        }
                        current += delta;
                        result.add(current);
                    }
                    if (input.available() != 0)
                    {
                        throw new IllegalArgumentException("trailing bytes in rowSet payload");
                    }
                    return result;
                }
                catch (IOException e)
                {
                    throw new IllegalArgumentException("invalid rowSet delta-varint payload", e);
                }
            default:
                throw new IllegalArgumentException(
                        "rowSet encoding is not supported by the initial codec: " + rowSet.getEncoding());
        }
    }

    private static long requireNonNegative(Long value)
    {
        if (value == null || value < 0)
        {
            throw new IllegalArgumentException("rowIds must be non-negative");
        }
        return value;
    }

    private static int checksum(byte[] bytes)
    {
        CRC32 crc32 = new CRC32();
        crc32.update(bytes);
        return (int) crc32.getValue();
    }

    private static void writeUnsignedVarLong(ByteArrayOutputStream output, long value)
            throws IOException
    {
        while ((value & ~0x7FL) != 0)
        {
            output.write((int) ((value & 0x7F) | 0x80));
            value >>>= 7;
        }
        output.write((int) value);
    }

    private static long readUnsignedVarLong(ByteArrayInputStream input) throws IOException
    {
        long value = 0;
        int shift = 0;
        while (shift < 64)
        {
            int next = input.read();
            if (next < 0)
            {
                throw new EOFException("truncated unsigned varlong");
            }
            value |= (long) (next & 0x7F) << shift;
            if ((next & 0x80) == 0)
            {
                return value;
            }
            shift += 7;
        }
        throw new IOException("unsigned varlong is too long");
    }
}
