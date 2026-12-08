package io.github.watchlink.appearance;

import org.junit.Test;
import java.io.*;
import java.util.Arrays;
import static org.junit.Assert.*;

public class WatchImageTest {
    @Test public void cutoutRemovesConnectedBackgroundButKeepsEnclosedDialDetails() {
        int[] pixels=new int[121];Arrays.fill(pixels,0xffffffff);
        for(int y=2;y<9;y++)for(int x=3;x<8;x++)pixels[y*11+x]=0xff222222;
        pixels[5*11+5]=0xffffffff;
        var cut=WatchImagePixels.cutout(pixels,11,11);
        assertEquals(3,cut.left());assertEquals(8,cut.right());assertEquals(2,cut.top());assertEquals(9,cut.bottom());
        assertEquals(0,cut.pixels()[0]);assertEquals(0xffffffff,cut.pixels()[5*11+5]);assertEquals(0xffffffff,pixels[0]);
    }
    @Test public void transparentBordersDoNotEraseBlackWatch() {
        int[] pixels=new int[100];for(int y=2;y<8;y++)for(int x=2;x<8;x++)pixels[y*10+x]=0xff000000;
        var cut=WatchImagePixels.cutout(pixels,10,10);
        assertEquals(0xff000000,cut.pixels()[55]);assertEquals(2,cut.left());assertEquals(8,cut.bottom());
    }
    @Test public void solidBackgroundAndUnboundedDimensionsAreRejected() {
        int[] blank=new int[25];Arrays.fill(blank,0xffffffff);
        assertThrows(IllegalArgumentException.class,()->WatchImagePixels.cutout(blank,5,5));
        assertThrows(IllegalArgumentException.class,()->WatchImagePixels.cutout(blank,5000,5000));
    }
    @Test public void remoteBlobMustBeCompleteBoundedAndMatchItsPublishedHash()throws Exception {
        byte[] source={1,2,3,4};String hash=WatchImageConfig.hash(source);
        assertArrayEquals(source,WatchImageConfig.read(new ByteArrayInputStream(source),hash));
        assertThrows(IOException.class,()->WatchImageConfig.read(new ByteArrayInputStream(new byte[]{1,2}),hash));
        byte[] large=new byte[WatchImageConfig.MAX_BYTES+1];
        assertThrows(IOException.class,()->WatchImageConfig.read(new ByteArrayInputStream(large),WatchImageConfig.hash(large)));
        assertThrows(IllegalArgumentException.class,()->WatchImageConfig.fileName("../private"));
        assertEquals("watch_image_"+hash+".webp",WatchImageConfig.fileName(hash));
    }
}
