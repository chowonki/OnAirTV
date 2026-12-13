package kr.onair.tv;

import android.graphics.*;
import android.view.MotionEvent;
import android.view.View;
import java.text.SimpleDateFormat;
import java.util.*;
import static kr.onair.tv.MainActivity.*;
import kr.onair.tv.Guide.Program;

/** TV-first 16:9 layout. All focus movement is handled on the activity's D-pad path. */
final class TvScreen extends View {
    static final int BG=0xff100c1b, TEXT=0xfff7f8fa, INK=0xff111a2c, SUB=0xffa5b4ca, MUTED=0xff8393ab,
            LINE=0xff253148, HOT=0xffc9c0ff, ACTIVE=0xfffff8ef, PAPER=0xff221e31;
    final MainActivity a;
    final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    final Typeface strong=Typeface.create("sans-serif",Typeface.BOLD),normal=Typeface.create("sans-serif",Typeface.NORMAL);
    final Bitmap mark;
    final SimpleDateFormat time=fmt("HH:mm"),date=fmt("M월 d일  EEEE"),day=fmt("M.d (E)");
    final List<Hit> hits=new ArrayList<>();
    float scale,dx,dy;Canvas g;long now;
    final Path star=new Path();
    private static SimpleDateFormat fmt(String pattern){
        SimpleDateFormat f=new SimpleDateFormat(pattern,Locale.KOREAN);
        f.setTimeZone(TimeZone.getTimeZone("Asia/Seoul"));return f;
    }
    TvScreen(MainActivity app){
        super(app);a=app;
        mark=BitmapFactory.decodeResource(getResources(),R.drawable.tv_mark);
        setFocusable(true);setFocusableInTouchMode(true);setClickable(true);requestFocus();
        for(int i=0;i<10;i++){
            double angle=Math.PI*i/5-Math.PI/2;float r=i%2==0?1:.49f;
            float x=(float)Math.cos(angle)*r,y=(float)Math.sin(angle)*r;
            if(i==0)star.moveTo(x,y);else star.lineTo(x,y);
        }
        star.close();
    }
    static class Hit { RectF area; Runnable fn; Hit(RectF r,Runnable f){area=r;fn=f;} }
    void tap(float x,float y,float w,float h,Runnable fn){hits.add(new Hit(new RectF(x,y,x+w,y+h),fn));}
    float startY;
    private Runnable clicked;
    private boolean validHits;
    void invalidateHits(){validHits=false;}
    @Override public boolean performClick(){
        if(a.loading||!a.active)return false;
        Runnable target=clicked;
        clicked=null;
        super.performClick();
        if(target!=null)target.run();
        else a.activate();
        return true;
    }
    @Override public boolean onTouchEvent(MotionEvent e){
        if(scale==0)return false;
        float x=(e.getX()-dx)/scale,y=(e.getY()-dy)/scale;
        if(e.getActionMasked()==MotionEvent.ACTION_DOWN){startY=y;return true;}
        if(e.getActionMasked()==MotionEvent.ACTION_UP&&!a.loading&&validHits){
            if(Math.abs(y-startY)>44){a.navigate(y>startY?-1:1);return true;}
            for(int i=hits.size()-1;i>=0;i--)if(hits.get(i).area.contains(x,y)){
                clicked=hits.get(i).fn;
                try {performClick();} finally {clicked=null;}
                break;
            }
        }
        return true;
    }
    void brush(int c){p.setStyle(Paint.Style.FILL);p.setShader(null);p.setColor(c);}
    void box(float x,float y,float w,float h,float r,int color){
        brush(color);g.drawRoundRect(x,y,x+w,y+h,r,r,p);
    }
    void fade(float x,float y,float w,float h,float r,int left,int right){
        brush(TEXT);p.setShader(new LinearGradient(x,y,x+w,y+h,left,right,Shader.TileMode.CLAMP));
        g.drawRoundRect(x,y,x+w,y+h,r,r,p);p.setShader(null);
    }
    void dot(float x,float y,float r,int c){brush(c);g.drawCircle(x,y,r,p);}
    void icon(float x,float y,float w){brush(TEXT);g.drawBitmap(mark,null,new RectF(x,y,x+w,y+w*0.647f),p);}
    void fav(float x,float y,float s,int c){g.save();g.translate(x,y);g.scale(s,s);brush(c);g.drawPath(star,p);g.restore();}
    void font(float size,boolean bold,int color){
        brush(color);p.setTextSize(size);p.setTypeface(bold?strong:normal);p.setTextAlign(Paint.Align.LEFT);
    }
    String fit(String s,float w){
        if(s==null||w<=0)return "";
        if(p.measureText(s)<=w)return s;
        int count=p.breakText(s,true,Math.max(0,w-p.measureText("…")),null);return s.substring(0,count)+"…";
    }
    void label(String s,float x,float y,float size,int c,boolean bold,float w){
        font(size,bold,c);g.drawText(fit(s,w),x,y,p);
    }
    void right(String s,float x,float y,float size,int c,boolean bold){
        font(size,bold,c);p.setTextAlign(Paint.Align.RIGHT);g.drawText(s,x,y,p);
    }
    void mid(String s,float x,float y,float size,int c,boolean bold,float width){
        font(size,bold,c);p.setTextAlign(Paint.Align.CENTER);g.drawText(fit(s,width),x,y,p);
    }
    void para(String value,float x,float base,float width,float size,float gap,int limit,int color,boolean bold){
        font(size,bold,color);
        String t=value.replace('\n',' ').replace('\r',' ').trim();
        for(int i=0;i<limit&&!t.isEmpty();i++){
            int n=p.breakText(t,true,width,null);
            if(n>=t.length()||i==limit-1){g.drawText(fit(t,width),x,base,p);break;}
            int sp=t.lastIndexOf(' ',n);
            if(sp>n*.62f)n=sp;
            if(n<1)break;
            g.drawText(t.substring(0,n),x,base,p);base+=gap;t=t.substring(n).trim();
        }
    }
    void track(float x,float y,float w,float h,Program show,int bg,int fg){
        box(x,y,w,h,h/2,bg);
        if(show!=null){
            float ratio=Math.max(0,Math.min(1,(now-show.start)/(float)(show.end-show.start)));
            box(x,y,Math.max(h,w*ratio),h,h/2,fg);
        }
    }
    String stamp(long t){return time.format(new Date(t));}
    String range(Program t){return stamp(t.start)+"  –  "+stamp(t.end);}
    int first(int pos,int count,int rows){return Math.max(0,Math.min(pos-rows/2,count-rows));}
    String title(Channel c){return (c.number.isEmpty()?"":c.number+"   ")+c.name;}
    String noGuide(Channel c){return c.radio?"오디오 채널":"편성 정보 없음";}
    void frame(){
        fade(0,0,1280,720,0,0xff211932,0xff0d0a14);
        icon(47,33,48);label("온에어 TV",107,60,28,ACTIVE,true,205);
        if(a.refreshing){
            dot(785,49,4,HOT);label("편성표 갱신 중",797,55,16,SUB,false,145);
        }
        right(date.format(new Date(now)),1110,56,19,SUB,false);
        right(stamp(now),1232,60,29,TEXT,true);
        box(48,86,1184,1,0,LINE);
    }
    void hint(float x,String key,String what){
        font(16,true,TEXT);float w=Math.max(33,p.measureText(key)+19);
        box(x,661,w,29,7,0xff263449);mid(key,x+w/2,681,16,TEXT,true,w-5);
        label(what,x+w+10,682,17,SUB,false,190);
    }
    void footer(){box(48,644,1184,1,0,LINE);}
    static final int VIOLET=0xff5438ec, LILAC=0xffc6baff, CORAL=0xffff633d, GRAPHITE=0xff130f20;
    final SimpleDateFormat fullDate=fmt("yyyy.M.d(E) HH:mm");
    final SimpleDateFormat capturedAt=fmt("HH:mm:ss");
    final Path crop=new Path();
    void photo(LiveFrames.Frame frame,float x,float y,float w,float h,float radius){
        RectF area=new RectF(x,y,x+w,y+h);
        g.save();
        if(radius>0){
            crop.reset();crop.addRoundRect(area,radius,radius,Path.Direction.CW);
            g.clipPath(crop);
        }
        brush(TEXT);g.drawBitmap(frame.bitmap,null,area,p);
        g.restore();
    }
    void timestamp(LiveFrames.Frame frame,int x,int y){
        box(x,y,112,27,6,0xc0090814);
        symbol(7,x+15,y+13,16,0xffeceaff);
        right(capturedAt.format(new Date(frame.wall)),x+102,y+19,16,TEXT,true);
    }
    String number(Channel c){
        if(c.number.isEmpty())return c.radio?"FM":"–";
        return c.number.length()<3?("000"+c.number).substring(c.number.length()):c.number;
    }
    void outline(float x,float y,float w,float h,float r,float stroke,int color){
        brush(color);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(stroke);
        g.drawRoundRect(x,y,x+w,y+h,r,r,p);
    }
    void linear(float x,float y,float w,float h,boolean vertical,int...colors){
        brush(TEXT);p.setShader(new LinearGradient(x,y,vertical?x:x+w,vertical?y+h:y,colors,null,Shader.TileMode.CLAMP));
        g.drawRect(x,y,x+w,y+h,p);p.setShader(null);
    }
    void symbol(int which,float x,float y,float size,int color){
        g.save();g.translate(x,y);g.scale(size/24f,size/24f);brush(color);
        p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(2.15f);p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);
        if(which==0){
            Path b=new Path();b.moveTo(-10,-1);b.lineTo(0,-10);b.lineTo(10,-1);b.lineTo(8,-1);
            b.lineTo(8,9);b.lineTo(2,9);b.lineTo(2,2);b.lineTo(-2,2);b.lineTo(-2,9);b.lineTo(-8,9);
            b.lineTo(-8,-1);b.close();g.drawPath(b,p);
        }else if(which==1){
            g.drawRoundRect(-10,-8,10,8,2,2,p);g.drawLine(-3,-8,-3,8,p);
            g.drawLine(-10,-2,10,-2,p);g.drawLine(-10,3,10,3,p);
        }else if(which==2)fav(0,0,12,color);
        else if(which==3){g.drawCircle(-2,-2,7,p);g.drawLine(3,3,9,9,p);}
        else if(which==4){
            g.drawCircle(0,0,7.8f,p);g.drawCircle(0,0,2.6f,p);p.setStrokeWidth(3);
            for(int i=0;i<8;i++){g.drawLine(0,-8,0,-10,p);g.rotate(45);}
        }else if(which==5){
            for(int i=-1;i<=1;i++)g.drawLine(-8,i*6,8,i*6,p);
        }else if(which==6){
            Path b=new Path();b.moveTo(-6,-9);b.lineTo(9,0);b.lineTo(-6,9);b.close();
            p.setStyle(Paint.Style.FILL);g.drawPath(b,p);
        }else if(which==7){
            g.drawCircle(0,0,9,p);g.drawLine(0,-5,0,0,p);g.drawLine(0,0,4,2,p);
        }
        g.restore();p.setStrokeCap(Paint.Cap.BUTT);p.setStrokeJoin(Paint.Join.MITER);
    }
    void art(Channel ch,float x,float y,float w,float h,float round){
        RectF area=new RectF(x,y,x+w,y+h);g.save();
        if(round>0){Path clip=new Path();clip.addRoundRect(area,round,round,Path.Direction.CW);g.clipPath(clip);}
        HomeArt.draw(g,area,ch);g.restore();
    }
    void stationName(Channel c,float x,float y,int size,int width){
        float fs=size;
        while(fs>size*.42f){font(fs,true,TEXT);if(p.measureText(c.name)<=width)break;fs--;}
        p.setTextAlign(Paint.Align.CENTER);
        p.setShadowLayer(9,0,3,0x8a000012);g.drawText(fit(c.name,width),x,y+fs*.34f,p);p.clearShadowLayer();
    }
    void homeScreen(){
        Channel current=a.featured();if(current==null)return;
        Program t=a.guide.current(current,now),next=a.guide.next(current,now);
        int base=0xff090810;
        g.drawColor(base);
        LiveFrames.Frame photo=a.frames.get(current,now);
        art(current,376,-10,920,518,0);
        if(photo!=null){
            photo(photo,376,-10,920,518,0);
            box(376,-10,920,518,0,0xdd090810);
        }
        linear(375,-10,677,520,false,base,0xc4090810,0x00090810);
        linear(0,0,1280,155,true,0xd5090810,0x00090810);
        linear(0,325,1280,190,true,0x00090810,base);
        if(photo==null){
            stationName(current,936,236,95,494);
            if(!current.number.isEmpty())mid("CH   "+number(current),936,328,21,0xffe2e0f3,true,365);
        }else{
            photo(photo,673,151,549,309,14);
            outline(673,151,549,309,14,1,0x42ffffff);
            timestamp(photo,1097,420);
        }
        // Top search and direct shortcuts
        icon(115,39,40);label("온에어 TV",167,62,22,TEXT,true,230);
        boolean searchOn=a.homeLevel==0&&a.topIndex==0;
        box(467,30,318,49,26,searchOn?ACTIVE:0x90191626);outline(467,30,318,49,26,1,0x79eeeafa);
        symbol(3,498,54,22,searchOn?INK:TEXT);
        label("채널 · 지금 방송 검색",525,61,18,searchOn?INK:0xffdad5eb,false,242);
        tap(465,28,322,54,a::search);
        for(int i=1;i<=3;i++){
            final int opt=i==3?4:i;int x=957+(i-1)*58;
            boolean on=a.homeLevel==0&&a.topIndex==i;
            dot(x,54,on?26:21,on?VIOLET:0xf5faf9ff);
            if(on)outline(x-26,28,52,52,26,2,TEXT);
            symbol(opt,x,54,23,on?TEXT:0xff322778);
            if(on)mid(MENU[opt],x,107,16,TEXT,true,165);
            tap(x-27,28,54,54,()->a.openHomeAction(opt));
        }
        right(stamp(now),1222,63,25,TEXT,true);
        // Live programme and selectable actions
        box(118,166,57,26,5,0xffda3343);mid("LIVE",146,185,15,TEXT,true,55);
        label((photo!=null?number(current)+"  ":"")+current.name+"    ·    "+current.group,188,186,19,TEXT,true,465);
        String hero=t==null?current.name:t.title;
        int textWidth=photo==null?595:535;
        font(45,true,TEXT);boolean two=p.measureText(hero)>textWidth;
        para(hero,115,two?249:269,textWidth,45,57,2,TEXT,true);
        if(t!=null){
            label(range(t),117,352,19,0xffefedf7,true,184);
            track(284,342,175,5,t,0x4ce7e6ed,0xffd1c7ff);
            label(((t.end-now+59999)/60000)+"분 남음",475,352,18,0xffe0deeb,false,154);
        }else label(noGuide(current),118,352,19,SUB,false,410);
        if(next!=null)label("다음   "+stamp(next.start)+"   "+next.title,118,385,18,0xffbcb7cb,false,textWidth-8);
        String[] buttons={"바로 시청","전체편성표","선호 채널"};
        for(int k=0;k<3;k++){
            final int action=k;int x=118+162*k;boolean sel=a.homeLevel==1&&a.item==k;
            box(x,414,150,49,8,sel?VIOLET:0xe4322f40);if(sel)outline(x-2,412,154,53,10,2,0xffc0b4ff);
            symbol(k==0?6:k,x+25,438,19,TEXT);
            label(buttons[k],x+46,445,18,TEXT,true,104);
            tap(x,414,150,49,()->{a.homeLevel=1;a.item=action;a.activate();});
        }
        label("지금 방영 중",118,513,23,TEXT,true,330);
        right((a.homeIndex+1)+" / "+a.homeChannels.size(),1220,513,16,0xffbdb9c9,false);
        int start=a.homeFirst();
        for(int i=start;i<Math.min(start+6,a.homeChannels.size());i++){
            final int idx=i;int x=118+228*(i-start);
            Channel c=a.homeChannels.get(i);Program pr=a.guide.current(c,now);
            boolean sel=i==a.homeIndex;
            LiveFrames.Frame small=a.frames.get(c,now);
            if(small==null){
                art(c,x,533,214,120,9);
                stationName(c,x+107,592,31,181);
            }else{
                photo(small,x,533,214,120,9);
                crop.reset();crop.addRoundRect(new RectF(x,533,x+214,653),9,9,Path.Direction.CW);
                g.save();g.clipPath(crop);
                linear(x,533,214,40,true,0xb9080712,0x00080712);
                linear(x,582,214,71,true,0x00080712,0xdc080712);
                g.restore();
                label(c.name,x+11,633,18,TEXT,true,190);
            }
            label(number(c),x+12,556,15,TEXT,true,68);
            if(a.favorites.contains(c.key))fav(x+193,551,9,0xffffd461);
            if(pr!=null)track(x+9,643,196,3,pr,0x46ffffff,0xfffdfaff);
            if(sel)outline(x-3,530,220,126,11,a.homeLevel==2?4:2,a.homeLevel==2?TEXT:0xff8272ed);
            label(pr==null?c.name:pr.title,x,681,17,sel?TEXT:0xffbebaca,sel,213);
            tap(x,533,214,150,()->{a.homeLevel=2;a.homeIndex=idx;a.activate();});
        }
        boolean expanded=a.homeLevel==3;
        if(expanded){
            box(0,0,1280,720,0,0x99020007);linear(0,0,374,720,false,0xff100d1b,0xfa151120,0x00100d1b);
            icon(37,39,41);label("온에어 TV",90,62,22,ACTIVE,true,200);
        }
        int[] centers={185,258,331,404,610};
        for(int i=0;i<5;i++){
            final int which=i;int y=centers[i];boolean pick=expanded?a.menuIndex==i:i==0;
            if(pick&&expanded)box(25,y-29,246,58,10,ACTIVE);
            if(!expanded&&pick)box(25,y-15,3,30,2,ACTIVE);
            int col=pick?(expanded?INK:TEXT):0xff918c9d;
            symbol(i,54,y,26,col);
            if(expanded)label(MENU[i],90,y+8,22,col,pick,176);
            tap(22,y-29,expanded?250:65,58,()->a.openHomeAction(which));
        }
    }
    String age(Program show){
        String r=show.rating;
        if(r.equals("0")||r.equalsIgnoreCase("all"))return "전체 관람가";
        if(r.equals("7")||r.equals("12")||r.equals("15")||r.equals("19"))return r+"세 이상";
        return r;
    }
    String metadata(Program show){
        String s=((show.end-show.start+59999)/60000)+"분";
        if(!show.category.isEmpty())s+="   ·   "+show.category;
        String rating=age(show);
        if(!rating.isEmpty())s+="   ·   "+rating;
        if(!show.episode.isEmpty()&&!show.title.contains(show.episode))
            s+="   ·   "+(show.episode.matches("[0-9]+")?show.episode+"회":show.episode);
        return s;
    }
    String airing(Program t,Channel c){
        if(t.start>now)return a.reserved(c,t)?"알림 등록됨":"방송 예정";
        if(t.end<=now)return "방송 종료";
        return "방송 중";
    }
    String nextShow(Channel c,long when){
        Program next=a.guide.next(c,when);
        if(next==null)return "";
        String d=day.format(new Date(next.start));
        return "다음   "+(d.equals(day.format(new Date(when)))?"":d+"  ")+stamp(next.start)+"   "+next.title;
    }
    String overview(Channel c,Program t){
        if(!t.description.isEmpty())return t.description;
        if(!t.subtitle.isEmpty())return t.subtitle;
        if(!t.cast.isEmpty())return "출연   "+t.cast;
        String next=nextShow(c,t.start);
        return next.isEmpty()?"제공된 프로그램 소개가 없습니다.":next;
    }
    void gridView(){
        Channel ch=a.selected();long t=a.at();
        int left=345, width=935, top=267, rowH=82;
        long span=90*60000L,half=30*60000L;
        long start=t/half*half;
        long end=start+span;
        float factor=width/(float)span;
        g.save();
        if(a.preview())g.clipRect(864,0,1280,234,Region.Op.DIFFERENCE);
        fade(0,0,1280,720,0,0xff2c203d,0xff120d1f);
        box(0,237,1280,483,0,GRAPHITE);
        g.restore();
        Channel tile=a.preview()?a.playing:ch;
        if(tile!=null){
            if(!a.preview()){
                LiveFrames.Frame frame=a.cursor<=now?a.frames.get(tile,now):null;
                if(frame!=null){
                    photo(frame,864,0,416,234,0);
                    timestamp(frame,1152,195);
                }else{
                    art(tile,864,0,416,234,0);
                    stationName(tile,1072,108,55,346);
                    mid(tile.group,1072,177,18,TEXT,false,359);
                }
            }
            box(1190,16,68,36,6,0x88090414);mid(number(tile),1224,42,23,TEXT,true,65);
        }
        String title=a.group.equals(RESULTS)?"검색 결과  ·  "+a.query:a.group;
        symbol(1,100,43,21,LILAC);label(title,125,51,21,LILAC,true,320);
        if(a.refreshing)label("갱신 중",461,50,15,0xffb9acd4,false,90);
        right(fullDate.format(new Date(now)),828,51,17,0xffd6d2e4,false);
        Program focused=a.focusProgram();
        if(ch!=null){
            String txt=focused==null?noGuide(ch):focused.title;
            label(ch.name+"    "+txt,87,98,30,TEXT,true,745);
            if(focused!=null){
                String when=day.format(new Date(focused.start))+"   "+range(focused);
                label(when+"   ·   "+metadata(focused)+"   ·   "+airing(focused,ch),88,135,17,0xffd3cbe8,true,745);
                para(overview(ch,focused),88,172,740,19,28,2,0xffedeaf7,false);
                tap(84,68,754,145,a::openGuide);
            }else{
                String next=nextShow(ch,t);
                label(!next.isEmpty()?next:ch.radio?"이 오디오 채널에는 프로그램 편성이 없습니다.":
                      "채널 설정에서 편성표를 새로고침하거나 XMLTV 파일을 열어 주세요.",88,148,19,SUB,false,740);
            }
        }
        box(77,236,1203,30,0,0xff100b1c);
        right(day.format(new Date(t)),left-22,258,16,0xffc7bfce,false);
        for(int j=0;j<3;j++){
            float x=left+j*width/3f;
            box(x,241,1,21,0,0xff5e566c);
            label(stamp(start+j*half),x+10,258,16,0xffc3bfcb,false,100);
        }
        int pos=first(a.index,a.shown.size(),5);
        final int currentIndex=a.index;
        for(int i=pos;i<Math.min(pos+5,a.shown.size());i++){
            int y=top+(i-pos)*rowH;final int row=i;boolean on=i==currentIndex;
            Channel c=a.shown.get(i);
            box(80,y,left-80,rowH,0,on?0xff211a2f:0xff191325);
            int ink=on?TEXT:0xffb6b0c4;
            label(number(c),98,y+49,20,ink,on,64);
            label(c.name,159,y+49,20,ink,true,142);
            fav(320,y+41,11,a.favorites.contains(c.key)?0xffffca60:0xff5e566e);
            tap(85,y,223,rowH,()->{a.mode=LIST;a.index=row;a.cursor=0;a.activate();});
            tap(306,y,38,rowH,()->{a.mode=LIST;a.index=row;a.favorite();});
            box(left,y,width,rowH,0,0xff181223);
            box(left,y,width,1,0,0xff42384e);
            box(left,y,1,rowH,0,0xff51465f);
            boolean drawn=false;float lastX=left;
            for(Program show:a.guide.programs(c)){
                if(show.end<=start)continue;
                if(show.start>=end)break;
                drawn=true;
                float x=left+Math.max(show.start-start,0)*factor;
                float w=left+Math.min(show.end-start,span)*factor-x;
                if(x-lastX>110)label("편성 미제공",lastX+10,y+48,16,MUTED,false,x-lastX-16);
                lastX=x+w;
                boolean live=now>=show.start&&now<show.end;
                boolean focus=on&&t>=show.start&&t<show.end;
                if(live)box(x,y+1,w,rowH-1,0,0xff31293e);
                box(x,y,1,rowH,0,0xff544b61);
                if(focus)box(x+1,y+1,Math.max(1,w-2),rowH-2,0,0xff292035);
                int fg=focus||live?TEXT:0xffbbb4c8;
                boolean alarm=a.reserved(c,show);
                if(w>32){
                    float pad=w<113?7:16;
                    label(show.title,x+pad,y+(focus?34:48),focus?21:20,fg,live||focus,w-pad*2);
                    if(focus&&w>73){
                        label(w>153?stamp(show.start)+"~"+stamp(show.end):stamp(show.start),x+pad,y+62,16,0xffe0daed,false,w-pad*2);
                        if(w>189&&show.start>now)symbol(7,x+w-25,y+55,18,alarm?CORAL:TEXT);
                    }else if(alarm)dot(x+w-10,y+12,4,CORAL);
                }else if(w>=9)mid("⋯",x+w/2,y+48,Math.min(16,w-2),fg,false,w);
                tap(x,y,w,rowH,()->{a.mode=LIST;a.index=row;a.cursor=show.start>System.currentTimeMillis()?show.start:0;a.render();});
            }
            if(!drawn)label(noGuide(c),left+18,y+49,19,MUTED,false,640);
            else if(1280-lastX>110)label("편성 미제공",lastX+10,y+48,16,MUTED,false,1264-lastX);
            if(on&&a.mode==LIST){
                float from=left,to=1280;
                if(focused!=null){
                    from=left+Math.max(0,focused.start-start)*factor;
                    to=left+Math.min(span,focused.end-start)*factor;
                }
                outline(from+1.5f,y+1.5f,Math.max(4,to-from-3),rowH-3,1,3,TEXT);
            }
        }
        box(77,677,1203,1,0,0xff53485e);
        if(now>=start&&now<end){
            float x=left+(now-start)*factor;
            box(x-1,235,2,442,0,0xd9ff6235);
            Path tab=new Path();tab.moveTo(x-7,235);tab.lineTo(x+7,235);tab.lineTo(x,243);tab.close();brush(CORAL);g.drawPath(tab,p);
            mid("NOW",x,231,14,CORAL,true,55);
        }
        label("‹",18,478,31,ACTIVE,false,19);label("메뉴",37,474,17,ACTIVE,true,40);
        tap(0,256,79,411,a::genres);
        if(ch==null){
            fav(704,393,27,LILAC);
            mid("등록한 선호 채널이 없습니다",704,462,25,TEXT,true,850);
            mid("전체편성표에서 확인을 길게 누른 다음 →로 선호 채널을 추가하세요",704,508,19,SUB,false,830);
        }
        label("←  메뉴",90,704,16,SUB,false,120);
        label("↑↓  채널 이동",238,704,16,SUB,false,170);
        label("← →  방송 이동",431,704,16,SUB,false,174);
        label(focused!=null&&focused.start>now?"OK  시청 알림":"OK  시청",644,704,16,SUB,false,172);
        label("OK 길게  프로그램 정보",826,704,16,LILAC,true,272);
        right((ch==null?"0":String.valueOf(a.index+1))+" / "+a.shown.size(),1221,704,16,TEXT,false);
        if(a.mode==RAIL)genreMenu();
    }
    void genreMenu(){
        box(0,0,1280,720,0,0x95070218);box(0,0,303,720,0,0xef100823);
        symbol(0,50,47,21,TEXT);label("홈",73,54,18,TEXT,true,45);
        symbol(4,149,47,20,TEXT);label("채널 설정",170,54,18,TEXT,true,118);
        tap(25,20,97,58,()->a.home(a.selected()));
        tap(125,20,161,58,a::openSettings);
        int n=a.groups.size()+3;int from=first(a.railIndex,n,12);
        for(int i=from;i<Math.min(n,from+12);i++){
            final int idx=i;
            String group=i==0?"홈으로":i==1?"프로그램 정보":i==n-1?"채널 설정":a.groups.get(i-2);
            int y=85+(i-from)*49;boolean pick=i==a.railIndex;
            if(pick){outline(26,y,253,43,1,2.5f,TEXT);right("OK",265,y+29,16,TEXT,false);}
            label(group,44,y+29,21,pick?TEXT:0xffd7d1e6,true,pick?178:228);
            tap(26,y,252,46,()->{a.railIndex=idx;a.chooseGenre();});
        }
        if(from+12<n)mid("⌄",149,697,24,SUB,false,50);
    }
    void schedule(){
        Channel c=a.selected();if(c==null)return;
        label(title(c),48,135,26,TEXT,true,368);
        if(!a.programs.isEmpty())
            right(day.format(new Date(a.programs.get(a.showIndex).start)),552,134,18,HOT,true);
        label("프로그램 정보",618,135,22,HOT,true,410);
        int n=a.programs.size(),s=first(a.showIndex,n,7);
        if(n==0){
            label(noGuide(c),49,208,24,SUB,false,510);
            art(c,618,161,595,335,12);
            stationName(c,916,329,62,525);
            para(c.radio?"이 오디오 채널에는 편성 정보가 없습니다.":"채널 설정에서 편성표를 새로고침하거나 해당 채널의 XMLTV 파일을 선택하세요.",619,547,590,20,30,2,SUB,false);
        }
        for(int i=s;i<Math.min(n,s+7);i++){
            final int row=i;Program t=a.programs.get(i);
            int y=158+67*(i-s);boolean pick=i==a.showIndex,live=now>=t.start&&now<t.end;
            box(46,y,518,59,9,pick?ACTIVE:0x45151124);
            if(live)dot(62,y+30,5,0xfff64c57);
            label(stamp(t.start),78,y+37,19,pick?0xff4824bb:(live?HOT:SUB),true,72);
            label(t.title,151,y+37,19,pick?INK:TEXT,pick,386);
            if(a.reserved(c,t))symbol(7,542,y+30,15,pick?INK:HOT);
            tap(46,y,518,59,()->{a.showIndex=row;a.render();});
        }
        if(n>0){
            Program t=a.programs.get(a.showIndex);
            if(a.favorites.contains(c.key))fav(793,127,11,0xffffcf52);
            right(airing(t,c),1224,133,18,t.start<=now&&t.end>now?0xffff817b:LILAC,true);
            box(585,111,1,512,0,0x44a899ce);
            font(29,true,TEXT);
            if(p.measureText(t.title)>1120)para(t.title,616,176,609,21,28,3,TEXT,true);
            else para(t.title,616,189,609,29,37,2,TEXT,true);
            label(day.format(new Date(t.start))+"    "+range(t),618,267,20,TEXT,true,607);
            label(metadata(t),618,301,19,LILAC,false,605);
            box(618,320,606,1,0,0x395d5d82);
            int y=359;
            if(!t.subtitle.isEmpty()&&!t.title.contains(t.subtitle)){
                label(t.subtitle,618,y,20,TEXT,true,607);y+=33;
            }
            if(!t.cast.isEmpty()){
                String cast=t.cast.replaceAll(",\\s*",", ");
                label("출연",618,y,18,HOT,true,53);
                font(18,false,TEXT);
                boolean wrap=p.measureText(cast)>548;
                para(cast,675,y,548,18,24,2,TEXT,false);y+=wrap?57:33;
            }
            if(!t.description.isEmpty()){
                int size=19,step=29;
                font(size,false,TEXT);
                while(size>16&&p.measureText(t.description)>560*(1+(574-y)/step)){
                    size--;step-=3;font(size,false,TEXT);
                }
                para(t.description,618,y,605,size,step,1+(574-y)/step,0xffe4dfed,false);
            }else{
                label("편성 자료에 줄거리가 없습니다.",618,y,18,SUB,false,605);
                y+=62;
                if(a.showIndex+1<n){
                    label("이후 편성",618,y,18,HOT,true,605);
                    for(int i=a.showIndex+1;i<Math.min(n,a.showIndex+4)&&y<590;i++){
                        Program follow=a.programs.get(i);
                        y+=36;label(stamp(follow.start),618,y,18,SUB,false,84);
                        label(follow.title,698,y,18,TEXT,false,525);
                    }
                }
            }
            if(!t.description.isEmpty())label(nextShow(c,t.start),618,613,17,SUB,false,607);
        }
        String f=a.favorites.contains(c.key)?"선호 채널 해제":"선호 채널 추가";
        footer();hint(48,"←","전체편성표");hint(252,"↑ ↓","편성 이동");hint(478,"OK",n>0&&a.programs.get(a.showIndex).start>now?"시청 알림":"실시간 시청");hint(733,"→",f);
        right(n==0?"":(a.showIndex+1)+"  /  "+n,1225,683,17,SUB,false);
    }
    void settings(){
        label("설정",50,144,29,TEXT,true,500);
        String[] labels=OPTIONS.clone();
        for(int i=0;i<labels.length;i++){
            final int k=i;boolean on=a.item==i;int y=164+i*58;
            box(46,y,496,54,10,on?ACTIVE:PAPER);
            label(labels[i],68,y+35,21,on?INK:TEXT,on,360);
            String tag=i==1?(a.auto?"켜짐":"꺼짐"):i==2?(a.customList?"사용자":"기본"):i==3?(a.customGuide?"사용자":"기본"):i==5?(a.bannerSeconds==0?"꺼짐":a.bannerSeconds+"초"):i==6?(a.thumbnails?"켜짐":"꺼짐"):i==0&&a.refreshing?"갱신 중":"›";
            right(tag,518,y+34,19,on?0xff4420c6:SUB,true);
            tap(46,y,496,54,()->{a.item=k;a.settingAction();});
        }
        int x=597;
        label("온에어 TV   /   1.3.1",x,142,19,HOT,true,600);
        String[] notes={
            "B tv 편성표를 받고 EPGShare 한국 편성과 대조해 줄거리와 출연 정보를 보완합니다. 갱신에 실패한 채널은 기존 편성을 유지합니다.",
            "앱을 사용하는 동안 12시간마다 기본 편성표를 갱신합니다. 직접 불러온 XMLTV 편성을 우선 표시합니다.",
            "저장 장치에서 M3U 또는 M3U8 파일을 선택합니다. UDP 멀티캐스트, HTTP 및 HLS 방송을 지원합니다.  (최대 4 MB)",
            "저장 장치에서 XMLTV 파일을 선택합니다. 채널 ID나 이름을 기준으로 연결합니다.  (최대 32 MB)",
            "앱에 포함된 SKB 채널과 B tv 편성표로 돌아갑니다. 선호 채널은 그대로 유지합니다.",
            "채널을 바꿀 때 미니 편성표가 자동으로 나타나는 시간입니다. 표시를 꺼도 시청 중 확인을 누르면 열립니다.",
            "홈과 전체편성표에서 방송 화면을 한 장씩 가져옵니다. 사진 속 시간은 화면을 가져온 시각입니다. 시청 중에는 갱신을 멈추고, 신호가 없으면 채널 그림을 표시합니다.",
            "전체편성표에서 확인을 길게 누르면 프로그램 정보가 열립니다. 이 화면에서 오른쪽 방향키를 누르면 선호 채널을 추가하거나 해제합니다."
        };
        para(notes[a.item],x,201,590,22,34,4,TEXT,false);
        box(x,343,630,1,0,LINE);
        if(a.item==7){
            label("시청 중",x,390,20,HOT,true,600);
            String[] keys={"↑ ↓  또는  CH + / −      채널 전환","확인                             미니 편성표","뒤로                             전체편성표","숫자 입력 후 확인        채널 번호로 이동"};
            for(int i=0;i<keys.length;i++)label(keys[i],x,432+43*i,20,TEXT,false,605);
        }else{
            label(a.customList?"내 채널 목록":"SKB 기본 채널",x,393,22,TEXT,true,580);
            int count=0;for(Channel c:a.channels)count+=c.urls.size();
            label(a.channels.size()+"개 채널   ·   "+count+"개 재생 주소",x,431,20,SUB,false,558);
            label(a.customGuide?"내 편성표 + 기본 편성표":"B tv 편성표",x,505,22,TEXT,true,555);
            String status=a.refreshing?"갱신 중":a.epgNote;
            label(String.format(Locale.KOREA,"%,d건",a.guide.size())+"   ·   한국 시간"+(status.isEmpty()?"":"   ·   "+status),x,543,19,SUB,false,628);
            int matched=0,tv=0;
            for(Channel ch:a.channels)if(a.isTv(ch)){tv++;if(a.guide.current(ch,now)!=null)matched++;}
            label("현재 방송 정보   "+matched+" / "+tv+"개 TV 채널",x,584,19,LILAC,true,615);
        }
        footer();hint(48,"↑ ↓","항목 이동");hint(261,"OK",a.item==7?"돌아가기":"선택");hint(447,"←","돌아가기");
    }
    void video(){
        Channel c=a.playing;
        boolean failed="error".equals(a.phase),running="playing".equals(a.phase);
        if(!running||a.audioOnly()){
            art(c,0,0,1280,720,0);box(0,0,1280,720,0,0xad05030c);
            icon(594,159,92);
            mid(title(c),640,278,35,TEXT,true,1060);
            mid(running?"오디오 재생 중":a.message,640,337,22,failed?0xffffccc0:TEXT,false,1140);
            if(failed){
                box(505,383,270,58,10,VIOLET);outline(505,383,270,58,10,2,LILAC);
                mid("확인    다시 연결",640,420,21,TEXT,true,259);
                mid("↑ ↓  채널 전환         뒤로  전체편성표",640,481,19,SUB,false,1000);
            }
        }
        boolean show=a.mini||a.infoVisible&&!failed;
        if(show){
            linear(0,0,1280,216,true,0x9002000a,0x0002000a);
            linear(0,434,1280,286,true,0x00080112,0x99080112,0xf4090614);
            p.setShadowLayer(6,1,2,0xb8000000);
            right(number(c),1220,115,66,TEXT,false);
            font(25,true,TEXT);right(fit(c.name,477),1220,154,25,TEXT,true);
            p.clearShadowLayer();
            Channel pick=a.mini&&a.selected()!=null?a.selected():c;
            long when=a.mini?a.at():now;
            Program showNow=a.guide.current(pick,when),after=a.guide.next(pick,when);
            box(1110,510,115,33,18,0xc00d0914);symbol(7,1132,526,17,TEXT);
            right(stamp(now),1207,533,19,TEXT,false);
            int bar=556,h=101;
            for(int i=0;i<2;i++){
                final int action=-1-i;boolean on=a.mini&&a.miniAction==action;
                float y=bar+i*h/2f;
                box(49,y,195,h/2f,0,on?0xeffbfafe:0x990a0814);
                box(49,y,195,1,0,0x60ffffff);
                symbol(i==0?5:4,77,y+25,20,on?INK:TEXT);
                label(i==0?"전체 편성표":"채널 설정",102,y+32,19,on?INK:TEXT,on,139);
                tap(49,y,195,h/2f,()->{a.mini=true;a.miniAction=action;a.activate();});
            }
            box(49,657,195,1,0,0x60ffffff);
            boolean chosen=a.mini&&a.miniAction==0;
            box(244,bar,229,h,0,chosen?0xecfcfcff:0xae6a6677);
            int ink=chosen?INK:TEXT;
            label(number(pick),263,617,30,ink,true,80);
            String name=pick.name;
            font(21,true,ink);
            if(p.measureText(name)>121)para(name,339,603,121,17,22,2,ink,true);
            else label(name,341,615,21,ink,true,124);
            if(a.favorites.contains(pick.key))fav(455,573,9,chosen?VIOLET:TEXT);
            box(473,bar,752,h,0,0xc1090711);
            label(showNow==null?noGuide(pick):showNow.title,500,598,25,TEXT,true,494);
            if(showNow!=null){
                label(stamp(showNow.start),500,636,18,ACTIVE,false,75);
                track(571,627,132,5,showNow,0xff5e5967,TEXT);
                label(stamp(showNow.end),716,636,18,ACTIVE,false,77);
                label(when>now&&showNow.start>now?(a.reserved(pick,showNow)?"알림 등록됨":"방송 예정"):"방송 중",811,635,16,0xffd9d2e2,false,174);
            }else label("확인  시청",500,636,18,ACTIVE,false,305);
            box(1017,575,1,62,0,0x4affffff);
            label(after==null?"다음 편성 없음":after.title,1041,611,19,0xffccc8d7,false,147);
            label("›",1197,617,30,SUB,false,25);
            if(chosen){
                outline(244,bar,981,h,1,2,TEXT);
                box(483,509,230,34,17,0xc00d0914);
                mid("OK 길게   프로그램 정보",598,532,17,TEXT,true,218);
                mid("⌃",350,553,29,TEXT,false,60);mid("⌄",350,680,29,TEXT,false,60);
            }
            tap(244,bar,768,h,a::activate);
            tap(1014,bar,209,h,()->{if(!a.mini)a.miniGuide();a.sideways(true);});
            tap(0,0,1280,495,a::activate);
        }else tap(0,0,1280,720,a::activate);
    }
    @Override protected void onDraw(Canvas canvas){
        super.onDraw(canvas);g=canvas;now=System.currentTimeMillis();hits.clear();
        scale=Math.min(getWidth()/1280f,getHeight()/720f);
        dx=(getWidth()-1280*scale)*.5f;dy=(getHeight()-720*scale)*.5f;
        if(a.mode!=WATCH&&!a.preview())canvas.drawColor(BG);
        canvas.save();canvas.translate(dx,dy);canvas.scale(scale,scale);
        if(a.loading||a.channels.isEmpty()){
            icon(586,246,108);mid("온에어 TV",640,387,39,ACTIVE,true,1050);
            mid(a.status,640,450,21,SUB,false,1050);
        }else if(a.mode==WATCH)video();
        else if(a.mode==HOME)homeScreen();
        else if(a.mode==SETTINGS){frame();settings();}
        else if(a.mode==GUIDE){frame();schedule();}
        else gridView();
        if(!a.note.isEmpty()){
            font(21,true,TEXT);float w=Math.min(1120,p.measureText(a.note)+64);
            box(640-w/2,45,w,58,15,0xfa32274c);outline(640-w/2,45,w,58,15,1,0x70dad2ff);mid(a.note,640,82,21,TEXT,true,w-26);
        }
        if(!a.digits.isEmpty()){
            box(980,28,241,85,16,ACTIVE);right(a.digits,1197,86,43,INK,true);
        }
        canvas.restore();g=null;validHits=true;
    }
}
