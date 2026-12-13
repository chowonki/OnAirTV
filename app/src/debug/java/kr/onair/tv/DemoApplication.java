package kr.onair.tv;
import android.app.Application;
import java.io.*;
import java.net.*;
public class DemoApplication extends Application {
    // The synthetic clip is exactly 450 frames at 30 fps. Preserve transport
    // counters and 90 kHz timestamps between loops during long preview tests.
    private static void shift(byte[] b,int i,long delta){
        long value=((b[i]&14L)<<29)|((b[i+1]&255L)<<22)|((b[i+2]&254L)<<14)
                    |((b[i+3]&255L)<<7)|((b[i+4]&254L)>>1);
        value+=delta;
        b[i]=(byte)((b[i]&241)|((value>>>29)&14));b[i+1]=(byte)(value>>>22);
        b[i+2]=(byte)((value>>>14)|1);b[i+3]=(byte)(value>>>7);b[i+4]=(byte)((value<<1)|1);
    }
    private static void stamp(byte[] b,int n,int j,int[] cc){
        long delta=j*15L*90000;
        for(int i=0;i+188<=n;i+=188){
            int pid=((b[i+1]&31)<<8)|(b[i+2]&255);
            if((b[i+3]&16)!=0)cc[pid]++;
            b[i+3]=(byte)((b[i+3]&240)|(cc[pid]&15));
            int p=i+4;
            if((b[i+3]&32)!=0){
                if((b[p]&255)>=7&&(b[p+1]&16)!=0){
                    long carry=delta>>>1;
                    for(int k=p+5;k>=p+2;k--){carry+=b[k]&255;b[k]=(byte)carry;carry>>>=8;}
                }
                p+=(b[p]&255)+1;
            }
            if((b[i+1]&64)==0 || p+14>i+188 || b[p]!=0||b[p+1]!=0||b[p+2]!=1)continue;
            if((b[p+7]&128)!=0)shift(b,p+9,delta);
            if((b[p+7]&64)!=0)shift(b,p+14,delta);
        }
    }
    public void onCreate(){
        super.onCreate();
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            public void onActivityCreated(android.app.Activity a, android.os.Bundle b) {
                if (!(a instanceof MainActivity)) return;
                MainActivity m=(MainActivity)a;
                new Runnable(){
                    public void run(){
                        if(m.isDestroyed())return;
                        if(m.playerView!=null && m.playerView.getPlayer()!=null){
                            androidx.media3.exoplayer.ExoPlayer p=(androidx.media3.exoplayer.ExoPlayer)m.playerView.getPlayer();
                            androidx.media3.exoplayer.DecoderCounters v=p.getVideoDecoderCounters();
                            android.util.Log.i("OnAirTiming",m.mode+" "+m.phase+" state="+p.getPlaybackState()+" pos="+p.getCurrentPosition()+" buffered="+p.getBufferedPosition()+" frames="+(v==null?"-":v.renderedOutputBufferCount+" dropped="+v.droppedBufferCount));
                        }
                        m.ui.postDelayed(this,750);
                    }
                }.run();
            }
            public void onActivityPaused(android.app.Activity a){}
            public void onActivityStarted(android.app.Activity a){}
            public void onActivityResumed(android.app.Activity a){}
            public void onActivityStopped(android.app.Activity a){}
            public void onActivityDestroyed(android.app.Activity a){}
            public void onActivitySaveInstanceState(android.app.Activity a, android.os.Bundle b){}
        });
        getSharedPreferences("tv",MODE_PRIVATE).edit().putBoolean("auto",false).apply();
        // Debug-only generated patterns. Ports 40020 (7 primary) and 40022 (9)
        // intentionally stay silent, without involving an external sender.
        startStream("sample.ts",44,40021); // 5
        startStream("test1.ts",45,40023);  // 7 alternate
        startStream("test2.ts",46,40024);  // 11
        startStream("test3.ts",47,40025);  // 73
        startStream("test4.ts",48,40026);  // 986
    }

    private void startStream(String asset, int address, int port) {
        new Thread(()->{
            try (MulticastSocket send=new MulticastSocket()){
                send.setTimeToLive(0);
                byte[] buf=new byte[7*188];
                int[] cc=new int[8192];
                InetAddress group=InetAddress.getByAddress(new byte[]{(byte)239,(byte)255,41,(byte)address});
                DatagramPacket packet=new DatagramPacket(buf,buf.length,group,port);
                long t=android.os.SystemClock.elapsedRealtime();
                for(int j=0;j<25;j++)try (DataInputStream in=new DataInputStream(getAssets().open(asset))){
                    // AssetInputStream.available() is the number of remaining bytes.
                    int size=in.available();
                    if(size<=0 || size%188!=0)throw new IOException("bad MPEG-TS fixture");
                    for(int offset=0;offset<size;){
                        int n=Math.min(buf.length,size-offset);
                        in.readFully(buf,0,n);
                        stamp(buf,n,j,cc);
                        packet.setLength(n);
                        send.send(packet);
                        offset+=n;
                        long due=t+j*15000L+offset*15000L/size;
                        long delay=due-android.os.SystemClock.elapsedRealtime();
                        if(delay>0)Thread.sleep(delay);
                    }
                }
            }catch(Exception e){android.util.Log.e("OnAirTest","synthetic test failed on "+port,e);}
        },"Fixture-"+port).start();
    }
}
