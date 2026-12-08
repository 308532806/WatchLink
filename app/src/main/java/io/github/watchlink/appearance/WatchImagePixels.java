package io.github.watchlink.appearance;

import java.util.Arrays;

/** Edge-connected background removal. Enclosed face details are preserved, including matching colors. */
public final class WatchImagePixels {
    public record Cutout(int[] pixels,int left,int top,int right,int bottom) {}
    public static Cutout cutout(int[] source,int width,int height) {
        if(width<2||height<2||width>2048||height>2048||source.length!=width*height)throw new IllegalArgumentException("Image dimensions");
        int edge=2*width+2*height-4;int[] red=new int[edge],green=new int[edge],blue=new int[edge];int n=0,transparent=0;
        for(int y=0;y<height;y++)for(int x=0;x<width;x++)if(x==0||y==0||x==width-1||y==height-1){
            int color=source[y*width+x];red[n]=(color>>16)&255;green[n]=(color>>8)&255;blue[n]=color&255;n++;if((color>>>24)<16)transparent++;
        }
        Arrays.sort(red);Arrays.sort(green);Arrays.sort(blue);int r=red[n/2],g=green[n/2],b=blue[n/2];boolean alpha=transparent>n/2;
        boolean[] removed=new boolean[source.length];int[] queue=new int[source.length];int head=0,tail=0;
        for(int y=0;y<height;y++)for(int x=0;x<width;x++)if(x==0||y==0||x==width-1||y==height-1){int i=y*width+x;if(background(source[i],r,g,b,alpha)){removed[i]=true;queue[tail++]=i;}}
        while(head<tail){int i=queue[head++],x=i%width,y=i/width;
            if(x>0)tail=add(i-1,source,removed,queue,tail,r,g,b,alpha);
            if(x+1<width)tail=add(i+1,source,removed,queue,tail,r,g,b,alpha);
            if(y>0)tail=add(i-width,source,removed,queue,tail,r,g,b,alpha);
            if(y+1<height)tail=add(i+width,source,removed,queue,tail,r,g,b,alpha);
        }
        int left=width,top=height,right=0,bottom=0;int[] pixels=source.clone();
        for(int i=0;i<pixels.length;i++) {
            if(removed[i]){pixels[i]=0;continue;}if((pixels[i]>>>24)<16)continue;
            int x=i%width,y=i/width;left=Math.min(left,x);right=Math.max(right,x+1);top=Math.min(top,y);bottom=Math.max(bottom,y+1);
            int neighbors=0;if(x>0&&removed[i-1])neighbors++;if(x+1<width&&removed[i+1])neighbors++;if(y>0&&removed[i-width])neighbors++;if(y+1<height&&removed[i+width])neighbors++;
            if(neighbors>0)pixels[i]=(pixels[i]&0xffffff)|((pixels[i]>>>24)*(4-neighbors)/4<<24);
        }
        if(right<=left||bottom<=top)throw new IllegalArgumentException("No foreground");
        return new Cutout(pixels,left,top,right,bottom);
    }
    private static int add(int i,int[] src,boolean[] removed,int[] queue,int tail,int r,int g,int b,boolean alpha){
        if(!removed[i]&&background(src[i],r,g,b,alpha)){removed[i]=true;queue[tail++]=i;}return tail;
    }
    private static boolean background(int color,int r,int g,int b,boolean alpha){
        if((color>>>24)<16)return true;if(alpha)return false;
        int dr=((color>>16)&255)-r,dg=((color>>8)&255)-g,db=(color&255)-b;return dr*dr+dg*dg+db*db<=36*36;
    }
    private WatchImagePixels(){}
}
