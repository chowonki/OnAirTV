package kr.onair.tv;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.LruCache;

/** Text-free ident artwork. All geometry is authored in a 640 × 360 frame.
 * The screen owns clipping, channel labels and focus treatments. */
final class HomeArt {
    private static final int WHITE = 0xfff5fdff;
    private static final int DEEP = 0xff070e24;
    private static final Shader.TileMode CLAMP = Shader.TileMode.CLAMP;
    private static final Paint blit = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    // Share a few large hero images and a full row of cards across repaints.
    private static final LruCache<Long, Bitmap> tiles = new LruCache<Long, Bitmap>(8 * 1024 * 1024) {
        @Override protected int sizeOf(Long key, Bitmap value) {
            return value.getAllocationByteCount();
        }
    };

    static void draw(Canvas canvas, RectF bounds, Channel c) {
        if (c == null || bounds.isEmpty()) return;
        int width = bounds.width() <= 280 ? 320 : bounds.width() <= 520 ? 608 : 1008;
        int seed = 31 * c.group.hashCode() + c.name.hashCode();
        long key = ((long) seed << 16) | (c.radio ? 4096 : 0) | width;
        Bitmap art = tiles.get(key);
        if (art == null) {
            art = Bitmap.createBitmap(width, width * 9 / 16, Bitmap.Config.ARGB_8888);
            Canvas g = new Canvas(art);
            g.scale(width / 640f, width / 640f);
            new HomeArt(g, seed).render(c);
            tiles.put(key, art);
        }
        canvas.drawBitmap(art, null, bounds, blit);
    }

    private final Canvas g;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Path path = new Path();
    private int bits;
    private final int variation;

    private HomeArt(Canvas canvas, int seed) {
        g = canvas;
        bits = seed ^ Integer.rotateLeft(seed, 13) ^ 0x614fbd63;
        variation = ((bits ^ (bits >>> 10)) & Integer.MAX_VALUE) % 4;
    }

    private float random() {
        bits = bits * 1664525 + 1013904223;
        return (bits >>> 8) / 16777216f;
    }

    private void render(Channel c) {
        String group = c.group;
        if (c.radio || group.contains("뮤직") || group.contains("음악")) vinyl();
        else if (group.contains("스포츠") || c.name.contains("SPOTV")) arena();
        else if (group.contains("영화") || c.name.contains("OCN")) cinema();
        else if (group.contains("뉴스") || c.name.equals("YTN")) world();
        else if (c.name.equals("KBS2")) prism();
        else if (c.name.equals("MBC") || group.contains("쇼핑")) studio();
        else if (group.contains("지상파") || group.contains("교육") || group.contains("UHD")) silk();
        else prism();

        // A quiet center leaves the station name legible even on small cards.
        glow(320, 182, 245, 102, 0x93000720);
        gradient(0, 0, 0, 360, 0x37000619, 0x00000619, 0x00000619, 0x74000619);
        g.drawRect(0, 0, 640, 360, p);
    }

    private static int alpha(int color, int a) { return (color & 0xffffff) | a << 24; }
    private void solid(int color) {
        p.setStyle(Paint.Style.FILL);
        p.setShader(null);
        p.setColor(color);
    }
    private void gradient(float x1, float y1, float x2, float y2, int... colors) {
        solid(WHITE);
        p.setShader(new LinearGradient(x1, y1, x2, y2, colors, null, CLAMP));
    }
    private void field(int a, int b, int c) {
        gradient(0, 0, 640, 340, a, b, c);
        g.drawRect(0, 0, 640, 360, p);
    }
    private void stroke(float width) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(width);
    }
    private void glow(float x, float y, float rx, float ry, int color) {
        solid(WHITE);
        p.setShader(new RadialGradient(x, y, rx, color, alpha(color, 0), CLAMP));
        g.save();
        g.scale(1, ry / rx, x, y);
        g.drawCircle(x, y, rx, p);
        g.restore();
    }
    private void sparkle(float x, float y, float s, int color) {
        glow(x, y, s, s * .45f, alpha(color, 184));
        glow(x, y, s * 1.75f, 2.5f, WHITE);
        solid(WHITE);
        g.drawCircle(x, y, 1.5f, p);
    }
    private void band(float... xy) {
        path.rewind();
        path.moveTo(xy[0], xy[1]);
        for (int i = 2; i < xy.length; i += 2) path.lineTo(xy[i], xy[i+1]);
        path.close();
        g.drawPath(path, p);
    }
    private void arc(float x, float y, float rx, float ry, float angle, float sweep) {
        g.drawArc(x-rx, y-ry, x+rx, y+ry, angle, sweep, false, p);
    }
    private void flip() { g.scale(-1, 1, 320, 180); }

    private void silk() {
        int a, b;
        switch (variation) {
            case 0: a = 0xff318cff; b = 0xff77f7ff; break;
            case 1: a = 0xff704bff; b = 0xffb5acff; break;
            case 2: a = 0xff008eaf; b = 0xff57ffe3; break;
            default: a = 0xff334eff; b = 0xff7edbff;
        }
        field(a, 0xff07194a, 0xff112784);
        glow(595, 65, 340, 185, alpha(b, 161));
        g.save();
        if (variation % 2 == 1) flip();
        for (int i = 0; i < 4; i++) {
            float x = 23 * i, y = i * 28;
            path.rewind();
            path.moveTo(-40, 39 + y);
            path.cubicTo(140 + x, -120 + y, 258 + x, 232 - y, 682, 25 - y);
            path.lineTo(680, -100);
            path.lineTo(-40, -100);
            path.close();
            gradient(24, 42 + y, 600, -44 + y, alpha(b, 150), alpha(a, 120), 0x06070e39, alpha(b, 157));
            g.drawPath(path, p);
            stroke(.9f);
            g.drawPath(path, p);
        }
        for (int i = 0; i < 13; i++) {
            float t = i / 12f;
            path.rewind();
            path.moveTo(-40, 230 - 75 * t);
            path.cubicTo(167, 433 + 65 * t, 406, 273 + t * 214, 682, 36 + t * 167);
            path.lineTo(680, 490);
            path.lineTo(-40, 490);
            path.close();
            if (i % 4 == 0) {
                gradient(7, 270, 561, 105, a, 0xff122150, a, b);
                g.drawPath(path, p);
            }
            gradient(0, 240, 644, 180, alpha(b, 195), 0x102071ee, alpha(WHITE, 230));
            stroke(i % 4 == 0 ? 2.7f : .75f);
            g.drawPath(path, p);
        }
        sparkle(557, 163, 43, b);
        g.restore();
    }

    private void world() {
        field(0xff164576, 0xff071c47, 0xff007fa7);
        glow(511, 135, 300, 252, 0xdd00b8ff);
        g.save();
        if (variation == 2) flip();
        g.rotate(-16, 476, 219);
        float cx = 476, cy = 219, r = 190;
        solid(WHITE);
        p.setShader(new RadialGradient(cx, cy, r,
                new int[]{0xff061533, 0xff0c3870, 0xff0c5898, 0xff35baf8, 0xffdcfdff},
                new float[]{0, .71f, .92f, .99f, 1}, CLAMP));
        g.drawCircle(cx, cy, r, p);
        solid(0x50b3f6ff);
        stroke(.75f);
        for (int i=1; i<=7; i++) {
            arc(cx, cy, r * (float)Math.sin(i * .202), r, 0, 360);
        }
        for (int i=-6; i<=6; i++) {
            float y = i*28f, dx = (float)Math.sqrt(r*r-y*y);
            g.drawLine(cx-dx, cy+y, cx+dx, cy+y, p);
        }
        // Stippled meridians imply land masses without a literal map.
        solid(0x9fe2fcff);
        for (int i=-22; i<23; i++) {
            double lat=i*.064, rad=r*Math.cos(lat);
            for (int j=-22; j<23; j++) {
                double lon=j*.068, w = Math.sin(lon*6+lat*4) + .6*Math.cos(lat*7-lon*3)
                        + .5*Math.sin(lat*14+lon*11) + .28*Math.cos(lon*18);
                if (w>.48) g.drawCircle(cx+(float)(rad*Math.sin(lon)), cy+(float)(r*Math.sin(lat)),
                        (float)(2.3*Math.cos(lon)+.4), p);
            }
        }
        for (int k=0; k<3; k++) {
            gradient(100, 160, 639, 160, 0x00ffffff, 0x4bbdefff, 0xffebfeff, 0x5f70dfff);
            stroke(k == 0 ? 2.8f : .8f);
            arc(475, 202, 347 + k*21, 69 + k*13, -12, 213);
        }
        sparkle(512, 261, 49, 0xffb1fbff);
        g.restore();
        for (int i=0; i<22; i++) {
            solid(0x3b9cddff);
            float x=random()*235, y=random()*355;
            g.drawRect(x, y, x+1+random()*49, y+1.4f, p);
        }
    }

    private void arena() {
        int light = variation==1 ? 0xff90ff5e : variation==2 ? 0xffffb51f :
                variation==3 ? 0xffff4255 : 0xff29f5ec;
        field(0xff153c61, 0xff070e24, 0xff182450);
        glow(42, 32, 270, 169, 0xff329fff);
        glow(569, 51, 232, 180, alpha(light, 180));
        g.save();
        if (variation%2 == 0) flip();
        for (int i = 0; i < 8; i++) {
            float x=i*97-260;
            gradient(x, 315, x+210, 42, 0x00ffffff, 0x24000010, 0x5a93ebff);
            band(x,373,x+56,373,x+310,-5,x+217,-5);
        }
        for (int i=0; i<2; i++) {
            g.save();
            if (i == 1) flip();
            gradient(70,60,253,326, 0x77efffff, 0x00c2fcff);
            band(9,32,128,61,443,329,93,330);
            for (int j=0; j<11; j++) for (int k=0; k<3; k++) {
                solid(0xc4effaff);
                g.drawCircle(8+j*11,29+j*3+k*8,3.2f,p);
            }
            sparkle(85,62,66,0xffa1f4ff);
            g.restore();
        }
        gradient(0,244,0,360,0x12071930,0xff07162a);
        g.drawRect(0,244,640,360,p);
        for(int i=0;i<11;i++) {
            float x=i*10, y=x*.59f;
            gradient(0,295,640,213,light,0x11061725,alpha(light,244));
            stroke(i==2?8:i==7?4:1.4f);
            path.rewind();
            path.moveTo(-40,253+y);
            path.lineTo(347+x,303+y);
            path.lineTo(690+x,13+2*y);
            g.drawPath(path,p);
        }
        gradient(483,119,599,235,0x00efffff,light);
        band(435,269,570,106,657,59,657,95);
        sparkle(579,157,45,light);
        g.restore();
    }

    private void cinema() {
        int sun = variation<2 ? 0xffff9f50 : 0xffff5967;
        int sky = variation<2 ? 0xff6a3247 : 0xff532960;
        gradient(0, 0, 0, 335, 0xff091026, sky, sun);
        g.drawRect(0, 0, 640, 360, p);
        g.save();
        if (variation%2!=0) flip();
        glow(516, 191, 258, 232, alpha(sun, 213));
        glow(516, 191, 96, 96, alpha(WHITE, 175));
        gradient(0,133,0,239,0xfffff8bc,sun);
        g.drawCircle(516,187,52,p);
        for (int i=0;i<60;i++) {
            float x=random()*640, y=random()*218;
            solid(0x52fff6d5);
            g.drawCircle(x,y,.25f+random(),p);
        }
        for (int i=0; i<3; i++) {
            int base = i == 0 ? 0x58311537 : i == 1 ? 0xb91b1531 : 0xff0b0b20;
            float x=-10;
            while(x<640) {
                float w=11+random()*(14+i*9);
                float h=random()*69+(float)Math.pow(Math.abs(x-310)/320,2)*104;
                float top=245+39*i-h;
                solid(base);
                g.drawRect(x,top,x+w+.4f,384,p);
                g.drawRect(x+w*.24f,top-6,x+w*.83f,top,p);
                if(random()>.72f) g.drawRect(x+w*.5f,top-29,x+w*.5f+1.8f,top,p);
                if(i>0) {
                    solid(i==2?0x94ffaf60:0x65ffa86a);
                    for(int k=0;k<9;k++) {
                        float xx=x+3+5*(int)(random()*(w-5)/5), yy=top+6+6*(int)(random()*h/6);
                        g.drawRect(xx,yy,xx+2,yy+2.5f,p);
                    }
                }
                x+=w;
            }
        }
        glow(198,144,220,200,0x9d131433);
        // Oblique translucent film edge on the short side of the frame.
        g.rotate(17,66,180);
        gradient(13,90,94,90,0xd2070816,0x72130524,0xce100c1e);
        g.drawRect(13,-80,94,440,p);
        solid(0x74ffe7c3);
        for(int i=-6;i<32;i++) {
            g.drawRoundRect(18,i*15,25,i*15+9,1,1,p);
            g.drawRoundRect(82,i*15,89,i*15+9,1,1,p);
            if(i%3==0) g.drawRect(29,i*15,78,i*15+1.3f,p);
        }
        g.restore();
    }

    private void pearl(float x,float y,float r,int c,int shade) {
        solid(WHITE);
        p.setShader(new RadialGradient(x-.31f*r,y-.5f*r,r*1.53f,
                new int[]{WHITE,c,shade,0xff401a52,c,WHITE},
                new float[]{0,.26f,.74f,.87f,.975f,1},CLAMP));
        g.drawCircle(x,y,r,p);
        glow(x-r*.34f,y-r*.58f,r*.29f,r*.113f,0xbaffffff);
        gradient(x-r,y+r,x+r,y-r,0x128a77ff,0xefffffff,0x15ffffff);
        stroke(.96f);
        g.drawCircle(x,y,r-.4f,p);
    }

    private void studio() {
        int a=variation==0?0xffa684ff:variation==1?0xffffa781:
                variation==2?0xff76daf2:0xffff73ba;
        int b=variation==2?0xff2358aa:variation==1?0xffbf3558:0xff8f36aa;
        field(b,0xff391d5c,0xffb04877);
        glow(584, 59, 258, 244, alpha(a,208));
        glow(71, 297, 212, 174, alpha(b,255));
        g.save();
        if (variation<2) flip();
        g.rotate(-30, 322, 181);
        for (int k=0; k<5; k++) {
            float top = -41 + k*53;
            gradient(200,top,200,top+34,0x4dffdedb,0x00e6a4ff);
            g.drawRect(-100,top,756,top+34,p);
        }
        gradient(-8,104,492,215,a,WHITE,b,0xfff4bff7);
        stroke(3);
        arc(253,147,330,89,181,184);
        pearl(501,177,95,a,b);
        pearl(143,178,31,0xfffcb095,0xffb95069);
        gradient(-8,104,564,215,b,WHITE,a,0xfff4bff7);
        stroke(5);
        arc(253,147,330,89,-6,184);
        pearl(53,196,94,a,b);
        pearl(380,291,18,0xffffcba6,b);
        pearl(289,-9,40,a,b);
        pearl(546,344,63,0xfffcb095,0xffb95069);
        sparkle(455,218,36,0xffffc8ff);
        g.restore();
    }

    private void prism() {
        int a = variation == 0 ? 0xffaf6bff : variation == 1 ? 0xffff326a :
                variation == 2 ? 0xff336fff : 0xff11ccb6;
        int b = variation < 2 ? 0xff6430bf : 0xff1055a6;
        field(a,0xff120f3b,b);
        glow(541,240,205,214,alpha(a,164));
        glow(78,37,191,131,alpha(b,170));
        g.save();
        if(variation%2==1) flip();
        g.translate(342,174);
        g.rotate(11+variation*9);
        int n=variation>1 ? 5 : 6;
        for(int i=0;i<8;i++) {
            float r=519*(float)Math.pow(.817,i);
            g.rotate(-6);
            path.rewind();
            for(int j=0;j<n;j++) {
                double theta=2*Math.PI*j/n;
                float x=r*(float)Math.cos(theta), y=.78f*r*(float)Math.sin(theta);
                if(j==0) path.moveTo(x,y); else path.lineTo(x,y);
            }
            path.close();
            gradient(-r,0,r,r*.3f,alpha(a,201),alpha(b,240),0xff161642,alpha(b,241),alpha(a,232));
            if(i>=5) gradient(-r,0,r,r*.3f,alpha(b,222),0xff110f36,0xff0b1444);
            g.drawPath(path,p);
            gradient(-r,0,r,0,a,0xf9ffe9ff,alpha(a,92),alpha(WHITE,168),a);
            stroke(i%3==0 ? 2.8f : 1.25f);
            g.drawPath(path,p);
            if(i==3 || i==5) sparkle(r,0,43,a);
        }
        g.restore();
    }

    private void vinyl() {
        int neon = variation%2 == 0 ? 0xff8affdb : 0xfffa6cff;
        field(0xff532475,0xff10213d,0xff125586);
        glow(531, 171, 235, 217, alpha(neon,171));
        g.save();
        if (variation<2) flip();
        solid(0xff070d1f);
        g.drawCircle(559,182,165,p);
        gradient(453,47,653,290,0xff577699,0xff090c1c,0xff272439,0xff080f1e,neon);
        stroke(1.65f);
        for(int i=0;i<30;i++)g.drawCircle(559,182,163-i*3.4f,p);
        gradient(510,126,629,228,neon,0xff4a46ce);
        g.drawCircle(559,182,55,p);
        solid(0xff0d152f);
        g.drawCircle(559,182,9,p);
        gradient(0,165,574,289,neon,0xffce5aff,0xff728dff,neon);
        for(int i=0;i<65;i++) {
            float x=i*9, cy=243+(float)Math.sin(i*.13)*38;
            float h=9+(1+(float)Math.cos(i*.24))*random()*(i<17?52:19);
            g.drawRoundRect(x,cy-h,x+4.2f,cy+h,2,2,p);
        }
        sparkle(114,273,48,neon);
        g.restore();
    }
}
