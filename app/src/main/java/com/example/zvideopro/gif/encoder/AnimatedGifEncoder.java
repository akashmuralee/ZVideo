package com.example.zvideopro.gif.encoder;

import android.graphics.Bitmap;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * Encodes a GIF89a animation.
 *
 * Based on Kevin Weiner's AnimatedGifEncoder (released to the public domain), itself derived
 * from Jef Poskanzer's GifEncoder and Adam Doppelt's ImageEncoder work.
 *
 * Modified for Z Video Pro:
 *
 *  1. Accepts an int[] of ARGB pixels directly (the renderer already has one) as well as a
 *     Bitmap, avoiding a copy per frame.
 *  2. setTransparent(color, exactMatch) — the original setTransparent() marks the palette
 *     entry *closest* to the key colour as transparent, which makes random video pixels
 *     vanish. With exactMatch, only pixels exactly equal to the key become transparent.
 *  3. Key pixels are excluded from NeuQuant training so they cannot steal palette slots,
 *     and the transparent index is a *reserved* least-used entry that is overwritten with
 *     the key colour after quantization.
 *  4. Non-key pixels that happen to quantize onto the reserved index are force-remapped to
 *     the next-nearest entry, so the video never develops see-through speckles.
 *
 * Together these are what make hard-edged transparent corners reliable.
 */
public class AnimatedGifEncoder {

    protected int width;
    protected int height;

    /** Transparent colour if given, else null. */
    protected Integer transparent = null;
    /** If true only pixels exactly equal to {@link #transparent} become transparent. */
    protected boolean transparentExactMatch = false;
    /** Transparent index in the colour table. */
    protected int transIndex;
    /** Background index written into the logical screen descriptor. */
    protected int bgIndex = 0;

    /** No repeat by default; 0 means loop forever. */
    protected int repeat = -1;
    /** Frame delay in hundredths of a second. */
    protected int delay = 0;

    protected boolean started = false;
    protected OutputStream out;

    protected int[] argbPixels;      // current frame ARGB pixels
    protected byte[] indexedPixels;  // converted frame indexed to palette
    protected int colorDepth;        // number of bit planes
    protected byte[] colorTab;       // RGB palette
    protected int[] usage = new int[256];

    protected boolean firstFrame = true;
    protected boolean sizeSet = false;
    /** Default sample interval for quantizer: 1 = best quality, 20 = fast. */
    protected int sample = 10;
    protected int dispose = -1;
    protected boolean closeStream = false;

    /**
     * Frame delay in milliseconds. Note that {@code setFrameRate} writes the SAME
     * centisecond field in different units — never mix the two.
     */
    public void setDelay(int ms) {
        delay = Math.round(ms / 10.0f);
    }

    /**
     * Sets the GIF frame disposal code. Use 2 (restore to background) whenever frames have
     * transparent regions, otherwise those regions reveal the previous frame and ghost.
     */
    public void setDispose(int code) {
        if (code >= 0) {
            dispose = code;
        }
    }

    /** Number of times the set of GIF frames should be played; 0 means forever. */
    public void setRepeat(int iter) {
        if (iter >= 0) {
            repeat = iter;
        }
    }

    /**
     * @param c          the transparent key colour (its alpha byte is ignored)
     * @param exactMatch when true, only pixels exactly equal to {@code c} are made
     *                   transparent; when false the legacy closest-entry behaviour is used
     */
    public void setTransparent(int c, boolean exactMatch) {
        transparent = c;
        transparentExactMatch = exactMatch;
    }

    public void setQuality(int quality) {
        if (quality < 1) quality = 1;
        sample = quality;
    }

    public void setSize(int w, int h) {
        if (started && !firstFrame) return;
        width = w;
        height = h;
        if (width < 1) width = 320;
        if (height < 1) height = 240;
        sizeSet = true;
    }

    public boolean addFrame(Bitmap im) {
        if (im == null) return false;
        int w = im.getWidth();
        int h = im.getHeight();
        int[] px = new int[w * h];
        im.getPixels(px, 0, w, 0, 0, w, h);
        return addFrame(px, w, h);
    }

    /**
     * Adds a frame from a raw ARGB pixel array. The array is consumed synchronously, so the
     * caller may reuse it immediately after this returns.
     */
    public boolean addFrame(int[] argb, int w, int h) {
        if ((argb == null) || !started) return false;
        boolean ok = true;
        try {
            if (!sizeSet) setSize(w, h);
            argbPixels = argb;
            analyzePixels();
            if (firstFrame) {
                writeLSD();
                writePalette();
                if (repeat >= 0) writeNetscapeExt();
            }
            writeGraphicCtrlExt();
            writeImageDesc();
            if (!firstFrame) writePalette();
            writePixels();
            firstFrame = false;
        } catch (IOException e) {
            ok = false;
        }
        return ok;
    }

    /** Flushes any pending data and writes the GIF trailer. */
    public boolean finish() {
        if (!started) return false;
        boolean ok = true;
        started = false;
        try {
            out.write(0x3b); // gif trailer
            out.flush();
            if (closeStream) out.close();
        } catch (IOException e) {
            ok = false;
        }

        transIndex = 0;
        out = null;
        argbPixels = null;
        indexedPixels = null;
        colorTab = null;
        closeStream = false;
        firstFrame = true;
        return ok;
    }

    public void setFrameRate(float fps) {
        if (fps != 0f) delay = Math.round(100f / fps);
    }

    /** The stream is NOT closed by {@link #finish()}; the caller owns it. */
    public boolean start(OutputStream os) {
        if (os == null) return false;
        boolean ok = true;
        closeStream = false;
        out = os;
        try {
            writeString("GIF89a"); // header
        } catch (IOException e) {
            ok = false;
        }
        return started = ok;
    }

    // ── Quantization ────────────────────────────────────────────────────────────

    /**
     * Analyzes the current frame, builds its palette, and produces indexedPixels.
     *
     * See the class comment for why key pixels are held out of training and why the
     * transparent index is reserved rather than discovered.
     */
    protected void analyzePixels() {
        int nPix = width * height;
        indexedPixels = new byte[nPix];

        final boolean exact = transparent != null && transparentExactMatch;
        final int key = transparent != null ? (transparent | 0xff000000) : 0;

        // Build the NeuQuant training buffer in B,G,R order, skipping key pixels so they
        // cannot consume palette slots that real video colour needs.
        byte[] train = new byte[nPix * 3];
        int t = 0;
        for (int i = 0; i < nPix; i++) {
            int pix = argbPixels[i];
            if (exact && (pix | 0xff000000) == key) continue;
            train[t++] = (byte) (pix & 0xff);         // blue
            train[t++] = (byte) ((pix >> 8) & 0xff);  // green
            train[t++] = (byte) ((pix >> 16) & 0xff); // red
        }
        if (t == 0) { // degenerate: an entirely transparent frame
            train[t++] = 0;
            train[t++] = 0;
            train[t++] = 0;
        }

        NeuQuant nq = new NeuQuant(train, t, sample);
        colorTab = nq.process(); // BGR per entry

        // Convert the palette from BGR to RGB for writing.
        for (int i = 0; i < colorTab.length; i += 3) {
            byte temp = colorTab[i];
            colorTab[i] = colorTab[i + 2];
            colorTab[i + 2] = temp;
        }

        // Pass 1: map non-key pixels and count palette usage.
        for (int i = 0; i < 256; i++) usage[i] = 0;
        int[] mapped = new int[nPix];
        for (int i = 0; i < nPix; i++) {
            int pix = argbPixels[i];
            if (exact && (pix | 0xff000000) == key) {
                mapped[i] = -1;
                continue;
            }
            int index = nq.map(pix & 0xff, (pix >> 8) & 0xff, (pix >> 16) & 0xff);
            mapped[i] = index;
            usage[index]++;
        }

        if (transparent != null) {
            if (exact) {
                // Reserve the least-used entry and make it the key colour outright.
                transIndex = 0;
                int best = Integer.MAX_VALUE;
                for (int i = 0; i < 256; i++) {
                    if (usage[i] < best) {
                        best = usage[i];
                        transIndex = i;
                        if (best == 0) break;
                    }
                }
                colorTab[transIndex * 3] = (byte) ((key >> 16) & 0xff);
                colorTab[transIndex * 3 + 1] = (byte) ((key >> 8) & 0xff);
                colorTab[transIndex * 3 + 2] = (byte) (key & 0xff);
            } else {
                transIndex = findClosest(transparent, -1);
            }
            bgIndex = transIndex;
        }

        // Pass 2: emit indices, force-remapping any real pixel that landed on the reserved
        // index so the video never develops see-through speckles.
        for (int i = 0; i < nPix; i++) {
            int index = mapped[i];
            if (index < 0) {
                indexedPixels[i] = (byte) transIndex;
            } else if (exact && index == transIndex) {
                indexedPixels[i] = (byte) findClosest(argbPixels[i], transIndex);
            } else {
                indexedPixels[i] = (byte) index;
            }
        }

        colorDepth = 8;
    }

    /** Nearest palette entry to {@code color}, optionally skipping {@code excludeIndex}. */
    protected int findClosest(int color, int excludeIndex) {
        if (colorTab == null) return -1;
        int r = (color >> 16) & 0xff;
        int g = (color >> 8) & 0xff;
        int b = color & 0xff;
        int minpos = 0;
        int dmin = Integer.MAX_VALUE;
        int len = colorTab.length;
        for (int i = 0; i < len; ) {
            int index = i / 3;
            int dr = r - (colorTab[i++] & 0xff);
            int dg = g - (colorTab[i++] & 0xff);
            int db = b - (colorTab[i++] & 0xff);
            if (index == excludeIndex) continue;
            int d = dr * dr + dg * dg + db * db;
            if (d < dmin) {
                dmin = d;
                minpos = index;
            }
        }
        return minpos;
    }

    // ── GIF structure ───────────────────────────────────────────────────────────

    protected void writeGraphicCtrlExt() throws IOException {
        out.write(0x21); // extension introducer
        out.write(0xf9); // GCE label
        out.write(4); // data block size
        int transp, disp;
        if (transparent == null) {
            transp = 0;
            disp = 0; // dispose = no action
        } else {
            transp = 1;
            disp = 2; // force clear if using transparent colour
        }
        if (dispose >= 0) {
            disp = dispose & 7; // user override
        }
        disp <<= 2;

        out.write(0 | disp | 0 | transp);

        writeShort(delay); // delay x 1/100 sec
        out.write(transIndex); // transparent colour index
        out.write(0); // block terminator
    }

    protected void writeImageDesc() throws IOException {
        out.write(0x2c); // image separator
        writeShort(0); // image position x,y = 0,0
        writeShort(0);
        writeShort(width); // image size
        writeShort(height);
        if (firstFrame) {
            out.write(0); // no LCT — GCT is used for the first (or only) frame
        } else {
            out.write(0x80 | 0 | 0 | 0 | 7); // specify normal LCT
        }
    }

    protected void writeLSD() throws IOException {
        writeShort(width); // logical screen size
        writeShort(height);
        out.write((0x80 | 0x70 | 0x00 | 7)); // GCT follows, 8-bit resolution, 256 entries
        out.write(bgIndex); // background colour index
        out.write(0); // pixel aspect ratio
    }

    protected void writeNetscapeExt() throws IOException {
        out.write(0x21); // extension introducer
        out.write(0xff); // app extension label
        out.write(11); // block size
        writeString("NETSCAPE" + "2.0"); // app id + auth code
        out.write(3); // sub-block size
        out.write(1); // loop sub-block id
        writeShort(repeat); // loop count (extra iterations, 0 = repeat forever)
        out.write(0); // block terminator
    }

    protected void writePalette() throws IOException {
        out.write(colorTab, 0, colorTab.length);
        int n = (3 * 256) - colorTab.length;
        for (int i = 0; i < n; i++) {
            out.write(0);
        }
    }

    protected void writePixels() throws IOException {
        LZWEncoder encoder = new LZWEncoder(width, height, indexedPixels, colorDepth);
        encoder.encode(out);
    }

    protected void writeShort(int value) throws IOException {
        out.write(value & 0xff);
        out.write((value >> 8) & 0xff);
    }

    protected void writeString(String s) throws IOException {
        for (int i = 0; i < s.length(); i++) {
            out.write((byte) s.charAt(i));
        }
    }

    /** Convenience for callers that want the encoder to own a buffered stream. */
    public boolean start(BufferedOutputStream os, boolean ownStream) {
        boolean ok = start(os);
        closeStream = ownStream;
        return ok;
    }
}
