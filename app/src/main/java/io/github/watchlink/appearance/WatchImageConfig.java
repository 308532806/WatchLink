package io.github.watchlink.appearance;

import java.io.*;
import java.security.MessageDigest;

/** Content-addressed remote blobs, published only after the complete file is durable. */
public final class WatchImageConfig {
    public static final String KEY="watch_card_image_hash";
    public static final int MAX_BYTES=200*1024;
    public static boolean validHash(String hash){return hash!=null&&hash.matches("[0-9a-f]{64}");}
    public static String fileName(String hash){if(!validHash(hash))throw new IllegalArgumentException("Image hash");return "watch_image_"+hash+".webp";}
    public static String hash(byte[] bytes) {
        try {
            byte[] digest=MessageDigest.getInstance("SHA-256").digest(bytes);StringBuilder hex=new StringBuilder(64);
            for(byte b:digest)hex.append(Character.forDigit((b>>>4)&15,16)).append(Character.forDigit(b&15,16));
            return hex.toString();
        }catch(Exception unavailable){throw new IllegalStateException(unavailable);}
    }
    public static byte[] read(InputStream stream,String expected)throws IOException {
        if(!validHash(expected))throw new IOException("Image hash");
        ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] buffer=new byte[8192];int count;
        while((count=stream.read(buffer))!=-1){if(count>MAX_BYTES-out.size())throw new IOException("Image size");out.write(buffer,0,count);}
        byte[] data=out.toByteArray();if(data.length==0||!hash(data).equals(expected))throw new IOException("Image incomplete");return data;
    }
    private WatchImageConfig(){}
}
