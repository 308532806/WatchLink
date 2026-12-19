package io.github.watchlink.xposed;

import android.net.Uri;
import android.os.Environment;
import android.provider.DocumentsContract;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/**
 * Shared helpers for watch-face (.hwt) storage path validation, filename sanitization,
 * description.xml metadata parsing, and saved library inspection.
 */
public final class WatchFaceFileCatalog {
    private static final int MAX_DESCRIPTION_BYTES = 128 * 1024;
    private static final int MAX_PREVIEW_BYTES = 2 * 1024 * 1024;
    private static final int MAX_DISPLAY_NAME_CHARS = 40;
    private static final Pattern INVALID_FILENAME_CHARS = Pattern.compile("[\\\\/:*?\"<>|\\p{Cntrl}]+");
    private static final Pattern MULTI_WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern TAG_TITLE_CN = Pattern.compile("<title-cn(?:\\s[^>]*)?>\\s*([^<]+?)\\s*</title-cn>", Pattern.CASE_INSENSITIVE);
    private static final Pattern TAG_TITLE = Pattern.compile("<title(?:\\s[^>]*)?>\\s*([^<]+?)\\s*</title>", Pattern.CASE_INSENSITIVE);
    private static final Pattern TAG_VERSION = Pattern.compile("<version(?:\\s[^>]*)?>\\s*([^<]+?)\\s*</version>", Pattern.CASE_INSENSITIVE);
    private static final Pattern TAG_AUTHOR = Pattern.compile("<author(?:\\s[^>]*)?>\\s*([^<]+?)\\s*</author>", Pattern.CASE_INSENSITIVE);

    public record HwtMetadata(String title, String version, String author) {
        public static final HwtMetadata EMPTY = new HwtMetadata("", "", "");
    }

    public record SavedWatchFace(
            File file,
            String fileName,
            String title,
            String version,
            String author,
            long sizeBytes,
            long lastModifiedMillis) {
        public String displayTitle() {
            if (title != null && !title.isEmpty()) return title;
            if (fileName.endsWith(".hwt") && fileName.length() > 4) {
                return fileName.substring(0, fileName.length() - 4);
            }
            return fileName;
        }
    }

    public static File resolveTreeDirectory(String treeUri) {
        if (treeUri == null || treeUri.isEmpty()) return null;
        try {
            Uri uri = Uri.parse(treeUri);
            if (!"content".equals(uri.getScheme())) return null;
            String authority = uri.getAuthority();
            if ("com.android.externalstorage.documents".equals(authority)) {
                String docId = DocumentsContract.getTreeDocumentId(uri);
                if (docId == null || docId.isEmpty()) return null;
                int colon = docId.indexOf(':');
                if (colon <= 0) return null;
                String volume = docId.substring(0, colon);
                String relative = docId.substring(colon + 1);
                File root = "primary".equalsIgnoreCase(volume)
                        ? Environment.getExternalStorageDirectory()
                        : new File("/storage", volume);
                File directory = relative.isEmpty() ? root : new File(root, relative);
                return canonicalWithin(root, directory);
            }
            if ("com.android.providers.downloads.documents".equals(authority)) {
                String docId = DocumentsContract.getTreeDocumentId(uri);
                if (docId == null) return null;
                if ("downloads".equals(docId)) {
                    return Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                }
                if (docId.startsWith("raw:")) {
                    return canonicalWithin(Environment.getExternalStorageDirectory(),
                            new File(docId.substring(4)));
                }
            }
        } catch (RuntimeException | LinkageError unavailable) {
            return null;
        }
        return null;
    }

    public static boolean isSupportedTreeUri(String treeUri) {
        return resolveTreeDirectory(treeUri) != null;
    }

    static File canonicalWithin(File root, File candidate) {
        try {
            String rootPath = root.getCanonicalPath();
            String candidatePath = candidate.getCanonicalPath();
            if (!candidatePath.equals(rootPath)
                    && !candidatePath.startsWith(rootPath + File.separator)) return null;
            return new File(candidatePath);
        } catch (IOException error) {
            return null;
        }
    }

    public static String sanitizeFileName(String raw) {
        if (raw == null) return "";
        String cleaned = INVALID_FILENAME_CHARS.matcher(raw).replaceAll("_");
        cleaned = MULTI_WHITESPACE.matcher(cleaned).replaceAll(" ").trim();
        while (cleaned.startsWith(".") || cleaned.startsWith("_")) {
            cleaned = cleaned.substring(1).trim();
        }
        while (cleaned.endsWith(".") || cleaned.endsWith("_")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1).trim();
        }
        if (cleaned.length() > MAX_DISPLAY_NAME_CHARS) {
            cleaned = cleaned.substring(0, MAX_DISPLAY_NAME_CHARS).trim();
        }
        return cleaned;
    }

    public static String normalizeHwtBaseName(String sourceName) {
        if (sourceName == null || sourceName.isEmpty()) return "watchface.hwt";
        if (sourceName.endsWith(".tmp") && sourceName.length() > 4) {
            return sourceName.substring(0, sourceName.length() - 4) + ".hwt";
        }
        if (sourceName.endsWith(".hwt")) return sourceName;
        return sourceName + ".hwt";
    }

    public static String buildOutputFileName(String displayTitle, String sourceName) {
        String base = normalizeHwtBaseName(sourceName);
        String safeTitle = sanitizeFileName(displayTitle);
        if (safeTitle.isEmpty()) return base;
        String lowerBase = base.toLowerCase(Locale.ROOT);
        if (lowerBase.startsWith(safeTitle.toLowerCase(Locale.ROOT) + "_")) return base;
        return safeTitle + "_" + base;
    }

    public static HwtMetadata parseHwtMetadata(byte[] hwtBytes) {
        if (hwtBytes == null || hwtBytes.length < 4) return HwtMetadata.EMPTY;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(hwtBytes))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (!entry.isDirectory() && isDescriptionEntry(entry.getName())) {
                    String xml = readUtf8Bounded(zip, MAX_DESCRIPTION_BYTES);
                    return parseDescriptionXml(xml);
                }
            }
        } catch (IOException ignored) {
        }
        return HwtMetadata.EMPTY;
    }

    public static HwtMetadata parseHwtMetadata(File file) {
        if (file == null || !file.isFile() || file.length() <= 0) return HwtMetadata.EMPTY;
        try (ZipFile zip = new ZipFile(file)) {
            ZipEntry direct = zip.getEntry("description.xml");
            if (direct != null && !direct.isDirectory()) {
                try (InputStream in = zip.getInputStream(direct)) {
                    return parseDescriptionXml(readUtf8Bounded(in, MAX_DESCRIPTION_BYTES));
                }
            }
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (!entry.isDirectory() && isDescriptionEntry(entry.getName())) {
                    try (InputStream in = zip.getInputStream(entry)) {
                        return parseDescriptionXml(readUtf8Bounded(in, MAX_DESCRIPTION_BYTES));
                    }
                }
            }
        } catch (IOException ignored) {
        }
        return HwtMetadata.EMPTY;
    }

    public static byte[] readPreviewBytes(File file) {
        if (file == null || !file.isFile() || file.length() <= 0) return null;
        try (ZipFile zip = new ZipFile(file)) {
            ZipEntry best = null;
            int bestScore = -1;
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) continue;
                int score = previewScore(entry.getName());
                if (score > bestScore) {
                    bestScore = score;
                    best = entry;
                }
            }
            if (best == null) return null;
            try (InputStream in = zip.getInputStream(best)) {
                return readBytesBounded(in, MAX_PREVIEW_BYTES);
            }
        } catch (IOException ignored) {
            return null;
        }
    }

    public static List<SavedWatchFace> listSavedWatchFaces(File directory) {
        List<SavedWatchFace> result = new ArrayList<>();
        if (directory == null || !directory.isDirectory()) return result;
        File[] files = directory.listFiles();
        if (files == null || files.length == 0) return result;
        for (File file : files) {
            if (file == null || !file.isFile()) continue;
            String name = file.getName();
            if (!name.toLowerCase(Locale.ROOT).endsWith(".hwt")) continue;
            HwtMetadata meta = parseHwtMetadata(file);
            result.add(new SavedWatchFace(
                    file,
                    name,
                    meta.title(),
                    meta.version(),
                    meta.author(),
                    file.length(),
                    file.lastModified()));
        }
        result.sort(Comparator.comparingLong(SavedWatchFace::lastModifiedMillis).reversed());
        return result;
    }

    public static HwtMetadata parseDescriptionXml(String xml) {
        if (xml == null || xml.isEmpty()) return HwtMetadata.EMPTY;
        String titleCn = decodeXmlEntities(extractTag(TAG_TITLE_CN, xml));
        String title = !titleCn.isEmpty() ? titleCn : decodeXmlEntities(extractTag(TAG_TITLE, xml));
        String version = decodeXmlEntities(extractTag(TAG_VERSION, xml));
        String author = decodeXmlEntities(extractTag(TAG_AUTHOR, xml));
        return new HwtMetadata(title, version, author);
    }

    private static boolean isDescriptionEntry(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.equals("description.xml") || lower.endsWith("/description.xml");
    }

    private static int previewScore(String name) {
        if (name == null) return -1;
        String lower = name.toLowerCase(Locale.ROOT);
        boolean isImage = lower.endsWith(".png") || lower.endsWith(".jpg")
                || lower.endsWith(".jpeg") || lower.endsWith(".webp");
        if (!isImage) return -1;
        if (lower.contains("preview/preview_0") || lower.endsWith("preview_0.png")) return 100;
        if (lower.contains("preview/icon_small") || lower.endsWith("icon_small.png")) return 90;
        if (lower.contains("preview/")) return 80;
        if (lower.contains("preview")) return 60;
        return -1;
    }

    private static String extractTag(Pattern pattern, String xml) {
        Matcher m = pattern.matcher(xml);
        return m.find() ? m.group(1).trim() : "";
    }

    private static String decodeXmlEntities(String value) {
        if (value == null || value.isEmpty()) return "";
        return value
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .trim();
    }

    private static String readUtf8Bounded(InputStream in, int maxBytes) throws IOException {
        byte[] data = readBytesBounded(in, maxBytes);
        return data == null ? "" : new String(data, StandardCharsets.UTF_8);
    }

    private static byte[] readBytesBounded(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > maxBytes) return null;
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private WatchFaceFileCatalog() {}
}
