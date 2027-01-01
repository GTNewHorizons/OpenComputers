package li.cil.oc.util;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.zip.GZIPInputStream;

import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTSizeTracker;
import net.minecraft.nbt.NBTTagCompound;

import org.apache.commons.io.input.BoundedInputStream;

/** Reads NBT that comes from players or their computers. */
public final class LimitedNBT {

    /** Limit for item tags passed in from Lua, in bytes. */
    public static final int MAX_ITEM_TAG_SIZE = 1024 * 1024;

    // The vanilla tracker only counts the serialized size, but even an empty tag takes about this much memory.
    private static final long OVERHEAD_BITS = 32 * 8;

    private LimitedNBT() {}

    public static NBTTagCompound read(DataInputStream stream, long maxSize) throws IOException {
        return CompressedStreamTools.func_152456_a(stream, new NBTSizeTracker(maxSize) {

            @Override
            public void func_152450_a(long bits) {
                // Array sizes are computed as int and can overflow.
                if (bits < 0) throw new IllegalArgumentException("invalid NBT array size");
                super.func_152450_a(bits + OVERHEAD_BITS);
            }
        });
    }

    public static NBTTagCompound readCompressed(byte[] data, int maxSize) throws IOException {
        try (DataInputStream stream = new DataInputStream(
                new BufferedInputStream(
                        new BoundedInputStream(new GZIPInputStream(new ByteArrayInputStream(data)), maxSize)))) {
            return read(stream, maxSize);
        }
    }
}
