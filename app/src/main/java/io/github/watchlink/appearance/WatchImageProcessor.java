package io.github.watchlink.appearance;

import android.content.Context;
import android.graphics.*;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import java.io.*;

/** Owner-UI worker only. Bounded local decoding, alpha cutout and an original neutral round shell. */
public final class WatchImageProcessor {
    public enum Mode { ORIGINAL, CUTOUT, ROUND_DIAL }
    public static Bitmap decode(Context context,Uri uri)throws IOException {
        byte[] bytes;
        try(InputStream in=context.getContentResolver().openInputStream(uri);ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            if(in==null)throw new IOException("Image unavailable");byte[] buffer=new byte[8192];int count;
            while((count=in.read(buffer))!=-1){if(count>20*1024*1024-out.size())throw new IOException("Image too large");out.write(buffer,0,count);}bytes=out.toByteArray();
        }
        BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(bytes,0,bytes.length,bounds);
        if(bounds.outWidth<2||bounds.outHeight<2||bounds.outWidth>25000||bounds.outHeight>25000||(long)bounds.outWidth*bounds.outHeight>100_000_000)throw new IOException("Image dimensions");
        BitmapFactory.Options options=new BitmapFactory.Options();options.inSampleSize=1;options.inPreferredConfig=Bitmap.Config.ARGB_8888;
        while(Math.max(bounds.outWidth,bounds.outHeight)/options.inSampleSize>1024)options.inSampleSize*=2;
        Bitmap decoded=BitmapFactory.decodeByteArray(bytes,0,bytes.length,options);if(decoded==null)throw new IOException("Image decode");
        int orientation=ExifInterface.ORIENTATION_NORMAL;
        try{orientation=new ExifInterface(new ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_NORMAL);}catch(IOException ignored){}
        Matrix matrix=new Matrix();
        switch(orientation) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1,1);
            case ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180);
            case ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1,-1);
            case ExifInterface.ORIENTATION_TRANSPOSE -> {matrix.setRotate(90);matrix.postScale(-1,1);}
            case ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90);
            case ExifInterface.ORIENTATION_TRANSVERSE -> {matrix.setRotate(-90);matrix.postScale(-1,1);}
            case ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90);
        }
        if(matrix.isIdentity())return decoded;
        Bitmap upright=Bitmap.createBitmap(decoded,0,0,decoded.getWidth(),decoded.getHeight(),matrix,true);if(upright!=decoded)decoded.recycle();return upright;
    }
    public static Bitmap prepare(Bitmap source,Mode mode) {
        if(mode!=Mode.CUTOUT)return source.copy(Bitmap.Config.ARGB_8888,false);
        int w=source.getWidth(),h=source.getHeight();int[] pixels=new int[w*h];source.getPixels(pixels,0,w,0,0,w,h);
        var cut=WatchImagePixels.cutout(pixels,w,h);
        Bitmap full=Bitmap.createBitmap(cut.pixels(),w,h,Bitmap.Config.ARGB_8888);
        Bitmap result=Bitmap.createBitmap(full,cut.left(),cut.top(),cut.right()-cut.left(),cut.bottom()-cut.top());
        if(result!=full)full.recycle();return result;
    }
    public static Bitmap render(Bitmap prepared,Mode mode,float zoom,float dx,float dy) {
        if(!Float.isFinite(zoom)||!Float.isFinite(dx)||!Float.isFinite(dy))throw new IllegalArgumentException("Image transform");
        zoom=Math.max(.5f,Math.min(2.5f,zoom));dx=Math.max(-1,Math.min(1,dx));dy=Math.max(-1,Math.min(1,dy));
        Bitmap result=Bitmap.createBitmap(512,512,Bitmap.Config.ARGB_8888);Canvas canvas=new Canvas(result);Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        float edge=mode==Mode.ROUND_DIAL?278:464;
        if(mode==Mode.ROUND_DIAL){shell(canvas,paint);canvas.save();Path circle=new Path();circle.addCircle(256,256,139,Path.Direction.CW);canvas.clipPath(circle);canvas.drawColor(Color.BLACK);}
        float scale=edge/(mode==Mode.ROUND_DIAL?Math.min(prepared.getWidth(),prepared.getHeight()):Math.max(prepared.getWidth(),prepared.getHeight()))*zoom;
        float w=prepared.getWidth()*scale,h=prepared.getHeight()*scale;
        paint.setShader(null);paint.setColor(Color.WHITE);canvas.drawBitmap(prepared,null,new RectF(256-w/2+dx*edge/2,256-h/2+dy*edge/2,256+w/2+dx*edge/2,256+h/2+dy*edge/2),paint);
        if(mode==Mode.ROUND_DIAL)canvas.restore();return result;
    }
    private static void shell(Canvas c,Paint p) {
        // Original geometric artwork, not an embedded manufacturer's product photograph.
        p.setColor(Color.rgb(35,38,42));c.drawRoundRect(190,20,322,492,30,30,p);
        p.setColor(Color.rgb(57,61,67));for(int y=42;y<490;y+=14)c.drawRoundRect(201,y,311,y+3,1,1,p);
        p.setColor(Color.rgb(143,150,159));c.drawRoundRect(411,214,427,248,5,5,p);c.drawRoundRect(410,285,420,311,4,4,p);
        p.setShader(new LinearGradient(100,100,405,405,new int[]{0xffcbd1d8,0xff666e78,0xffe6e9ee,0xff7b838c},null,Shader.TileMode.CLAMP));c.drawCircle(256,256,163,p);
        p.setShader(null);p.setColor(0xff15181d);c.drawCircle(256,256,149,p);p.setColor(0xff69717b);
        for(int i=0;i<60;i++){double a=i*Math.PI/30;float outer=146,inner=i%5==0?140:143;c.drawLine(256+(float)Math.sin(a)*inner,256-(float)Math.cos(a)*inner,256+(float)Math.sin(a)*outer,256-(float)Math.cos(a)*outer,p);}
    }
    public static byte[] encode(Bitmap bitmap)throws IOException {
        for(int quality:new int[]{92,82,68}) {
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            bitmap.compress(Build.VERSION.SDK_INT>=30?Bitmap.CompressFormat.WEBP_LOSSY:Bitmap.CompressFormat.WEBP,quality,out);
            byte[] bytes=out.toByteArray();if(bytes.length>0&&bytes.length<=WatchImageConfig.MAX_BYTES)return bytes;
        }
        throw new IOException("Image encoding too large");
    }
    public static boolean valid(byte[] bytes) {
        if(bytes==null||bytes.length==0||bytes.length>WatchImageConfig.MAX_BYTES)return false;
        BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(bytes,0,bytes.length,bounds);
        return bounds.outWidth>0&&bounds.outHeight>0&&bounds.outWidth<=512&&bounds.outHeight<=512;
    }
    private WatchImageProcessor(){}
}
