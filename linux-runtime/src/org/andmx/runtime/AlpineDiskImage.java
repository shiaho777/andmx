package org.andmx.runtime;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.util.zip.GZIPInputStream;

final class AlpineDiskImage {
    static void expand(InputStream input, RandomAccessFile output, long size) throws IOException {
        final int blockSize = 64 * 1024;
        try (DataInputStream data = new DataInputStream(new BufferedInputStream(new GZIPInputStream(input, blockSize)))) {
            if (data.readInt() != 0x414d5831 || data.readLong() != size || data.readInt() != blockSize) {
                throw new IOException("Invalid Alpine disk template");
            }
            long blocks = size / blockSize;
            byte[] buffer = new byte[blockSize];
            int previous = -1;
            output.setLength(0);
            while (true) {
                int index = data.readInt();
                if (index == blocks) break;
                if (index <= previous || index < 0 || index >= blocks) throw new IOException("Invalid Alpine disk block");
                data.readFully(buffer);
                output.seek((long) index * blockSize);
                output.write(buffer);
                previous = index;
            }
            if (data.read() != -1) throw new IOException("Trailing Alpine disk data");
            output.setLength(size);
        }
    }
}
