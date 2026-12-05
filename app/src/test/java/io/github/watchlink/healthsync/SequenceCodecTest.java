package io.github.watchlink.healthsync;
import org.junit.Test;import static org.junit.Assert.*;import java.io.*;import java.nio.charset.StandardCharsets;import java.util.Base64;import java.util.zip.GZIPOutputStream;
public class SequenceCodecTest {
 @Test public void nativeCompressionFormatsDecodeWithoutHostSymbols()throws Exception {String data="[1.5,-2,3]";var out=new ByteArrayOutputStream();try(var zip=new GZIPOutputStream(out)){zip.write(data.getBytes(StandardCharsets.UTF_8));}assertEquals(data,SequenceCodec.huawei(out.toString(StandardCharsets.ISO_8859_1)));assertEquals(data,SequenceCodec.ohealth(Base64.getEncoder().encodeToString(out.toByteArray())));}
 @Test public void externalSequenceCannotEscapeHostDirectory()throws Exception {File root=java.nio.file.Files.createTempDirectory("watchlink-sequence").toFile();try{SequenceCodec.external(root,"detailFilePath=../../outside");fail();}catch(IOException expected){assertEquals("SOURCE_SEQUENCE_FILE_INVALID",expected.getMessage());}finally{root.delete();}}
}
