package io.github.watchlink.healthsync;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.zip.GZIPInputStream;

/** Verified Huawei ISO-8859-1 GZIP and OPPO base64 GZIP formats; bounded public Java decoders. */
public final class SequenceCodec {
    public static final int LIMIT=8*1024*1024;
    public static String external(File files,String raw)throws IOException {
        if(raw==null)return null;
        String prefix=raw.startsWith("detailFilePath=")?"detailFilePath=":raw.startsWith("metadataFilePath=")?"metadataFilePath=":null;
        if(prefix==null)return raw;
        File root=new File(files,"hiSequence").getCanonicalFile(),file=new File(root,raw.substring(prefix.length())).getCanonicalFile();
        if(!root.equals(file.getParentFile())||!file.isFile()||file.length()>LIMIT)throw new IOException("SOURCE_SEQUENCE_FILE_INVALID");
        try(var in=new FileInputStream(file)){return new String(bounded(in),StandardCharsets.ISO_8859_1);}
    }
    public static String huawei(String raw)throws IOException {
        if(raw==null||raw.length()>LIMIT)throw new IOException("SOURCE_SEQUENCE_LIMIT");
        if(raw.length()>=2&&raw.charAt(0)==0x1f&&raw.charAt(1)==0x8b)return unzip(raw.getBytes(StandardCharsets.ISO_8859_1));
        return raw;
    }
    public static String encodeOhealth(String raw)throws IOException{if(raw==null||raw.length()>LIMIT)throw new IOException("TARGET_SEQUENCE_LIMIT");var bytes=new ByteArrayOutputStream();try(var gzip=new java.util.zip.GZIPOutputStream(bytes)){gzip.write(raw.getBytes(StandardCharsets.UTF_8));}return Base64.getEncoder().encodeToString(bytes.toByteArray());}
    public static String ohealth(String raw)throws IOException {
        if(raw==null||raw.length()>LIMIT)throw new IOException("TARGET_SEQUENCE_LIMIT");
        if(raw.startsWith("{" )||raw.startsWith("["))return raw;
        String prefix=raw.substring(0,Math.min(raw.length(),13));
        try{return unzip(Base64.getDecoder().decode(raw.substring(raw.lastIndexOf(prefix))));}
        catch(IllegalArgumentException e){throw new IOException("TARGET_SEQUENCE_ENCODING",e);}
    }
    private static String unzip(byte[] bytes)throws IOException {
        try(var in=new GZIPInputStream(new ByteArrayInputStream(bytes))){return new String(bounded(in),StandardCharsets.UTF_8);}
    }
    private static byte[] bounded(InputStream in)throws IOException {
        var out=new ByteArrayOutputStream();byte[] buffer=new byte[8192];int count;
        while((count=in.read(buffer))!=-1){if(out.size()+count>LIMIT)throw new IOException("SOURCE_SEQUENCE_LIMIT");out.write(buffer,0,count);}return out.toByteArray();
    }
    private SequenceCodec(){}
}
