package io.github.watchlink.xposed;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.Test;

public final class WatchFaceFileCatalogTest {

    @Test
    public void sanitizeAndBuildOutputFileName() {
        assertEquals("好运绒绒相伴_2187643173_2.1.1.hwt",
                WatchFaceFileCatalog.buildOutputFileName("好运绒绒相伴", "2187643173_2.1.1.tmp"));
        assertEquals("A_B_C_100_1.0.hwt",
                WatchFaceFileCatalog.buildOutputFileName("A/B:C*", "100_1.0.hwt"));
        // Do not duplicate title prefix if already present
        assertEquals("好运绒绒相伴_2187643173_2.1.1.hwt",
                WatchFaceFileCatalog.buildOutputFileName("好运绒绒相伴", "好运绒绒相伴_2187643173_2.1.1.hwt"));
        assertEquals("2187643173_2.1.1.hwt",
                WatchFaceFileCatalog.buildOutputFileName("   ...___   ", "2187643173_2.1.1"));
    }

    @Test
    public void parseDescriptionXmlDecodesEntities() {
        String xmlCn = "<HwTheme><title>Mint Hop Clock</title><title-cn>薄荷跳跳钟</title-cn><version>2.1.2</version></HwTheme>";
        assertEquals("薄荷跳跳钟", WatchFaceFileCatalog.parseDescriptionXml(xmlCn).title());

        String xml = "<HwTheme><title>Cat &amp; Dog</title><version>4.2.3</version><author>Dev &lt;1&gt;</author></HwTheme>";
        WatchFaceFileCatalog.HwtMetadata meta = WatchFaceFileCatalog.parseDescriptionXml(xml);
        assertEquals("Cat & Dog", meta.title());
        assertEquals("4.2.3", meta.version());
        assertEquals("Dev <1>", meta.author());
    }

    @Test
    public void parseZipBytesFileAndPreviewSelection() throws Exception {
        byte[] fakeSmall = new byte[]{1, 2, 3};
        byte[] fakeMain = new byte[]{9, 8, 7, 6};
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            zos.putNextEntry(new ZipEntry("description.xml"));
            zos.write("<HwTheme><title>撸铁猫咪</title><version>2.1.1</version><author>Tester</author></HwTheme>"
                    .getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            zos.putNextEntry(new ZipEntry("preview/icon_small.png"));
            zos.write(fakeSmall);
            zos.closeEntry();

            zos.putNextEntry(new ZipEntry("preview/preview_0.png"));
            zos.write(fakeMain);
            zos.closeEntry();
        }
        byte[] hwtBytes = baos.toByteArray();

        WatchFaceFileCatalog.HwtMetadata fromBytes = WatchFaceFileCatalog.parseHwtMetadata(hwtBytes);
        assertEquals("撸铁猫咪", fromBytes.title());
        assertEquals("2.1.1", fromBytes.version());

        File dir = Files.createTempDirectory("wl_hwt_test").toFile();
        try {
            File file = new File(dir, "2187195273_2.1.1.hwt");
            try (FileOutputStream fos = new FileOutputStream(file)) {
                fos.write(hwtBytes);
            }
            WatchFaceFileCatalog.HwtMetadata fromFile = WatchFaceFileCatalog.parseHwtMetadata(file);
            assertEquals("撸铁猫咪", fromFile.title());
            assertArrayEquals(fakeMain, WatchFaceFileCatalog.readPreviewBytes(file));

            List<WatchFaceFileCatalog.SavedWatchFace> listed = WatchFaceFileCatalog.listSavedWatchFaces(dir);
            assertEquals(1, listed.size());
            assertEquals("撸铁猫咪", listed.get(0).displayTitle());
            assertEquals("2.1.1", listed.get(0).version());
        } finally {
            for (File f : dir.listFiles()) f.delete();
            dir.delete();
        }
    }

    @Test
    public void canonicalWithinBlocksTraversal() throws Exception {
        File root = Files.createTempDirectory("wl_root").toFile();
        try {
            File inside = new File(root, "Ai");
            assertNotNull(WatchFaceFileCatalog.canonicalWithin(root, inside));
            File escaped = new File(root, "../outside");
            assertNull(WatchFaceFileCatalog.canonicalWithin(root, escaped));
            assertTrue(WatchFaceFileCatalog.sanitizeFileName("...").isEmpty());
        } finally {
            root.delete();
        }
    }
}
