package kr.onair.tv;

import android.app.Activity;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.FrameLayout;
import androidx.media3.ui.PlayerView;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class MainActivity extends Activity {
    static final int LIST=0, RAIL=1, GUIDE=2, WATCH=3, SETTINGS=4, HOME=5;
    static final String ALL="전체편성표", FAV="선호 채널", MISC="번호 미확인";
    static final String[] OPTIONS={"편성표 새로고침", "편성표 자동 갱신", "내 채널 목록 열기", "내 편성표 열기", "기본 목록과 편성표로 복귀", "미니 편성표 표시 시간", "실시간 방송 썸네일", "리모컨 사용법"};
    static final String[] MENU={"홈","전체편성표","선호 채널","채널 검색","채널 설정"};
    static final String RESULTS="검색 결과";
    final List<Channel> homeChannels=new ArrayList<>(), matches=new ArrayList<>();
    int homeLevel=1,homeIndex,menuIndex,topIndex,railIndex,returnMode=HOME,bannerSeconds;
    boolean mini,videoActive;
    int miniAction=0;
    long cursor;
    String query="";
    final Map<String,Long> alarms=new HashMap<>();
    final Map<Channel,Integer> goodAddress=new IdentityHashMap<>();
    int tuneVersion;
    long lastChannelKey;
    final Runnable dismissMini=()->{
        if(this.mode==WATCH){mini=false;infoVisible=false;syncPlaying();render();}
    };
    static final int OPEN_LIST=11, OPEN_GUIDE=12;
    final Handler ui=new Handler(Looper.getMainLooper());
    final ExecutorService local=Executors.newSingleThreadExecutor(), online=Executors.newSingleThreadExecutor();
    final List<String> groups=new ArrayList<>();
    final List<Channel> shown=new ArrayList<>();
    List<Channel> channels=Collections.emptyList();
    Set<String> favorites;
    Guide guide=Guide.EMPTY, provider=Guide.EMPTY, imported=Guide.EMPTY;
    List<Guide.Program> programs=Collections.emptyList();
    SharedPreferences prefs;
    TvScreen screen;
    LiveFrames frames;
    boolean thumbnails;
    Playback engine;
    PlayerView playerView;
    String group=ALL, status="채널을 불러오는 중", phase="", message="", note="", digits="", epgNote="";
    int mode=LIST,index=0,groupIndex=0,item=0,showIndex=0,urlIndex=0,loadVersion=0;
    boolean loading=true, refreshing,active,customList,customGuide,auto,infoVisible;
    Channel playing,lastChannel;
    long nextBack=0,lastRefreshCheck,lastBackHandled;
    private boolean held,okDown;
    private final Runnable hideNote=()->{note="";render();};
    private final Runnable hideInfo=()->{infoVisible=false;render();};
    private final Runnable enterNumber=this::tuneNumber;
    private final Runnable longHold=()->{
        if(okDown && (mode==LIST||mode==WATCH||mode==GUIDE||mode==HOME)){
            held=true;
            if(mode==LIST)openGuide();
            else if(mode==WATCH && mini && miniAction==0){toGridKeepingTime();openGuide();}
            else favorite();
        }
    };
    private final Runnable ticker=new Runnable(){
        public void run(){
            if(!active)return;
            checkAlarms();render();
            if(SystemClock.elapsedRealtime()-lastRefreshCheck>900000)checkRefresh();
            ui.postDelayed(this,10000);
        }
    };

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        prefs=getSharedPreferences("tv",MODE_PRIVATE);
        favorites=new HashSet<>(prefs.getStringSet("favorites",Collections.emptySet()));
        auto=prefs.getBoolean("auto",true);
        bannerSeconds=prefs.getInt("banner",5);
        thumbnails=prefs.getBoolean("thumbnails",true);
        for(Map.Entry<String,?> entry:prefs.getAll().entrySet())if(entry.getKey().startsWith("alarm:") && entry.getValue() instanceof Long)
            alarms.put(entry.getKey().substring(6),(Long)entry.getValue());
        FrameLayout root=new FrameLayout(this);
        playerView=new PlayerView(this);
        playerView.setUseController(false);
        playerView.setVisibility(View.GONE);
        root.addView(playerView, new FrameLayout.LayoutParams(-1,-1));
        screen=new TvScreen(this);
        frames=new LiveFrames(this,root);
        root.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{if(r!=or||b!=ob)layoutVideo();});
        root.addView(screen,new FrameLayout.LayoutParams(-1,-1));
        setContentView(root);
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::back);
        load();
    }

    private void immersive(){
        getWindow().getDecorView().setSystemUiVisibility(5894);
    }
    @Override public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);
        if(focus)immersive();
        else cancelHold();
    }
    @Override public void onStart(){
        super.onStart();active=true;immersive();
        if(videoActive&&playing!=null)startVideo();
        ui.post(ticker);
    }
    @Override public void onStop(){
        active=false;tuneVersion++;ui.removeCallbacks(ticker);cancelHold();clearDigits();
        frames.clear();
        if(engine!=null){engine.release();engine=null;}
        super.onStop();
    }
    @Override public void onDestroy(){
        frames.destroy();
        loadVersion++;local.shutdownNow();online.shutdownNow();ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
    private void cancelHold(){
        okDown=false;held=false;ui.removeCallbacks(longHold);
    }
    private void clearDigits(){digits="";ui.removeCallbacks(enterNumber);}
    void render(){frames.sync();screen.invalidateHits();screen.invalidate();}
    private void toast(String text){
        note=text;ui.removeCallbacks(hideNote);ui.postDelayed(hideNote,2700);render();
    }
    private void load(){
        frames.clear();
        goodAddress.clear();
        stopVideo();playing=null;lastChannel=null;matches.clear();query="";
        loading=true;status="채널과 편성표를 불러오는 중";render();
        int version=++loadVersion;
        File listFile=new File(getFilesDir(),"mine.m3u"), xmlFile=new File(getFilesDir(),"mine.xml");
        boolean useList=prefs.getBoolean("myList",false)&&listFile.exists();
        boolean useGuide=prefs.getBoolean("myGuide",false)&&xmlFile.exists();
        local.execute(()->{
            try{
                List<Channel> builtin=Listings.playlist(getAssets().open("channels.m3u8"));
                List<Channel> items=useList?Listings.playlist(new FileInputStream(listFile),builtin):builtin;
                if(items.isEmpty())throw new IOException("빈 채널 목록");
                Guide cache=Listings.cached(this);
                long now=System.currentTimeMillis();
                Guide base=Listings.needsFallback(cache,now)
                        ?Listings.restore(cache,Listings.xmltv(getAssets().open("guide.xml")),now):cache;
                Guide extra=useGuide?Listings.xmltv(new FileInputStream(xmlFile)):Guide.EMPTY;
                Guide g=useGuide?base.overlay(extra).enrich(base):base;
                ui.post(()->{
                    if(version!=loadVersion||isDestroyed())return;
                    channels=items;guide=g;provider=base;imported=extra;customList=useList;customGuide=useGuide;
                    loading=false;status="";epgNote="";
                    String key=prefs.getString("last","");
                    Channel initial=null;
                    for(Channel c:channels)if(c.key.equals(key))initial=c;
                    if(initial==null&&!useList)for(Channel c:channels)if("5".equals(c.number))initial=c;
                    makeGroups();
                    selectGroup(initial!=null&&!isTv(initial)?initial.group:ALL,initial);
                    home(initial);checkAlarms();checkRefresh();
                });
            }catch(Exception e){
                ui.post(()->{
                    if(version!=loadVersion||isDestroyed())return;
                    if(useList||useGuide){
                        prefs.edit().putBoolean("myList",false).putBoolean("myGuide",false).apply();
                        load();toast("불러오지 못해 기본 목록을 엽니다");
                    }else{status="목록을 읽지 못했습니다. 확인을 눌러 다시 시도하세요.";loading=false;render();}
                });
            }
        });
    }
    private void checkRefresh(){
        lastRefreshCheck=SystemClock.elapsedRealtime();
        if(active&&!loading&&auto&&!refreshing&&Listings.shouldRefresh(this))refresh(false);
    }
    private void refresh(boolean manual){
        if(refreshing){if(manual)toast("편성표를 갱신하고 있습니다");return;}
        refreshing=true;int version=loadVersion;
        Guide baseline=provider,extra=imported;
        if(manual)toast("B tv 편성표를 가져오는 중");
        online.execute(()->{
            try{
                Guide updated=Listings.refresh(this,baseline);
                Guide result=extra.size()==0?updated:updated.overlay(extra).enrich(updated);
                ui.post(()->{
                    refreshing=false;if(isDestroyed()||version!=loadVersion)return;
                    provider=updated;guide=result;
                    if(mode==GUIDE)openGuide();
                    epgNote=result.retainedChannels()==0?"갱신 완료":"일부 갱신 · "+result.retainedChannels()+"개 채널은 이전 편성 유지";
                    if(manual)toast(epgNote);
                    render();
                });
            }catch(Exception e){
                ui.post(()->{
                    refreshing=false;if(isDestroyed()||version!=loadVersion)return;
                    epgNote="갱신 실패 · 이전 편성표 유지";
                    if(manual)toast(epgNote);
                    render();
                });
            }
        });
        render();
    }
    boolean isTv(Channel c){return !c.radio && !MISC.equals(c.group);}
    void makeGroups(){
        groups.clear();groups.add(ALL);groups.add(FAV);
        LinkedHashSet<String> ordered=new LinkedHashSet<>();
        for(String s:new String[]{"지상파·종편","영화","스포츠","UHD","예능","뉴스","교육","홈쇼핑"})
            for(Channel c:channels)if(c.group.equals(s)){ordered.add(s);break;}
        for(Channel c:channels)if(!c.group.isEmpty())ordered.add(c.group);
        ordered.remove(ALL);ordered.remove(FAV);
        groups.addAll(ordered);
    }
    void selectGroup(String name, Channel preferred){
        if(!groups.contains(name)&&!RESULTS.equals(name))name=ALL;
        group=name;groupIndex=Math.max(0,groups.indexOf(name));shown.clear();index=0;
        for(Channel c:channels){
            if(ALL.equals(name)?isTv(c):FAV.equals(name)?favorites.contains(c.key):RESULTS.equals(name)?matches.contains(c):name.equals(c.group))shown.add(c);
        }
        if(shown.isEmpty()&&ALL.equals(name))shown.addAll(channels);
        if(preferred!=null&&shown.contains(preferred))index=shown.indexOf(preferred);
        render();
    }
    Channel selected(){return shown.isEmpty()?null:shown.get(index);}
    void favorite(){
        Channel c=mode==HOME?featured():mode==WATCH&&!mini?playing:selected();
        if(c==null)return;
        boolean add=favorites.add(c.key);
        if(!add)favorites.remove(c.key);
        prefs.edit().putStringSet("favorites",new HashSet<>(favorites)).apply();
        if((mode==LIST||mode==GUIDE) && group.equals(FAV)&&!add){
            int old=index;selectGroup(group,null);index=Math.min(old,Math.max(0,shown.size()-1));mode=LIST;
        }
        toast(c.name+(add?"  ·  선호 채널 등록":"  ·  선호 채널 해제"));
    }
    void openGuide(){
        if(selected()==null)return;
        long t=mode==GUIDE&&!programs.isEmpty()?programs.get(showIndex).start:at();
        mode=GUIDE;programs=guide.programs(selected());
        showIndex=0;
        while(showIndex+1<programs.size()&&programs.get(showIndex).end<=t)showIndex++;
        render();
    }
    void closeGuide(){
        if(!programs.isEmpty()){
            long selectedTime=programs.get(showIndex).start;
            cursor=selectedTime>System.currentTimeMillis()?selectedTime:0;
        }
        mode=LIST;render();
    }
    void openSettings(){
        returnMode=mode==HOME?HOME:LIST;mode=SETTINGS;item=0;render();
    }
    void adjust(int pos){
        if(shown.isEmpty())return;
        index=(pos%shown.size()+shown.size())%shown.size();render();
    }
    void play(Channel c){
        if(c==null)return;
        if(!shown.contains(c))selectGroup(isTv(c)?ALL:c.group,c);
        if(!shown.contains(c))return;
        index=shown.indexOf(c);
        if(playing!=null && !playing.key.equals(c.key))lastChannel=playing;
        boolean same=videoActive && c==playing && "playing".equals(phase);
        playing=c;mode=WATCH;cursor=0;mini=false;miniAction=0;ui.removeCallbacks(dismissMini);layoutVideo();
        if(same){info();return;}
        urlIndex=preferredAddress(c);
        prefs.edit().putString("last",c.key).apply();
        startVideo();
    }
    int preferredAddress(Channel channel){
        Integer address=goodAddress.get(channel);
        return address==null||address<0||address>=channel.urls.size()?0:address;
    }
    void startVideo(){
        if(!active||playing==null)return;
        int generation=++tuneVersion;
        Channel requested=playing;
        if(engine!=null)engine.stop();
        videoActive=true;phase="loading";message="방송 신호 연결 중";playerView.setVisibility(View.VISIBLE);layoutVideo();
        if(mode==WATCH)info();
        frames.preparePlayback(()->{
            if(!active||!videoActive||generation!=tuneVersion||playing!=requested)return;
            if(engine==null)engine=new Playback(this,playerView,this::playbackState);
            engine.play(requested.urls,urlIndex);
        });
    }
    void playbackState(String p,String m,int u){
        if(!videoActive||!active)return;
        phase=p;message=m;urlIndex=u;
        if("playing".equals(p)){
            goodAddress.put(playing,u);
            if(mode==WATCH&&!mini)info();
            if(engine!=null&&engine.unsupportedAudio())toast("이 기기에서 방송 음성을 재생할 수 없습니다");
        }else if("error".equals(p)){
            // A late failure after Back must not leave the guide in live-preview mode.
            if(mode!=WATCH)stopVideo();
            else{
                ui.removeCallbacks(dismissMini);ui.removeCallbacks(hideInfo);
                mini=false;miniAction=0;infoVisible=false;
            }
        }
        render();
    }
    boolean audioOnly(){
        return playing!=null&&(playing.radio||engine!=null&&"playing".equals(phase)&&engine.audioOnly());
    }
    void info(){
        ui.removeCallbacks(hideInfo);infoVisible=bannerSeconds>0;
        if(infoVisible)ui.postDelayed(hideInfo,bannerSeconds*1000L);
        render();
    }
    void layoutVideo(){
        if(!videoActive||screen==null||screen.getWidth()<=0)return;
        boolean small=mode!=WATCH;
        float s=Math.min(screen.getWidth()/1280f,screen.getHeight()/720f);
        FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)playerView.getLayoutParams();
        int w=small?Math.round(416*s):-1,h=small?Math.round(234*s):-1;
        int left=small?Math.round((screen.getWidth()-1280*s)/2+864*s):0;
        int top=small?Math.round((screen.getHeight()-720*s)/2):0;
        if(lp.width!=w||lp.height!=h||lp.topMargin!=top||lp.leftMargin!=left){
            lp.width=w;lp.height=h;lp.leftMargin=left;lp.topMargin=top;playerView.setLayoutParams(lp);
        }
    }
    void stopVideo(){
        tuneVersion++;
        ui.removeCallbacks(hideInfo);ui.removeCallbacks(dismissMini);
        if(engine!=null&&videoActive)engine.stop();
        videoActive=false;mini=false;infoVisible=false;phase="";playerView.setVisibility(View.GONE);
    }
    void syncPlaying(){
        cursor=0;miniAction=0;
        if(playing==null)return;
        if(!shown.contains(playing)||group.equals(FAV)&&!favorites.contains(playing.key))
            selectGroup(isTv(playing)?ALL:playing.group,playing);
        else index=shown.indexOf(playing);
    }
    boolean preview(){return videoActive&&mode!=WATCH&&playing!=null&&phase.equals("playing")&&!audioOnly();}
    void toGrid(){
        cursor=0;toGridKeepingTime();
    }
    void toGridKeepingTime(){
        if("error".equals(phase))stopVideo();
        ui.removeCallbacks(dismissMini);ui.removeCallbacks(hideInfo);
        mini=false;miniAction=0;infoVisible=false;mode=LIST;
        layoutVideo();render();
    }
    void grid(String which,Channel c){selectGroup(which,c);toGrid();}
    void returnToVideo(){
        syncPlaying();mini=false;mode=WATCH;layoutVideo();info();
    }
    void miniGuide(){
        if("error".equals(phase)){syncPlaying();toGrid();return;}
        syncPlaying();ui.removeCallbacks(hideInfo);infoVisible=false;mini=true;touchMini();
    }
    void touchMini(){
        ui.removeCallbacks(dismissMini);ui.postDelayed(dismissMini,15000);render();
    }
    void closeMini(){
        ui.removeCallbacks(dismissMini);mini=false;infoVisible=false;syncPlaying();render();
    }
    void genres(){railIndex=groupIndex+2;mode=RAIL;render();}
    void chooseGenre(){
        if(railIndex==0){home(playing!=null?playing:selected());return;}
        if(railIndex==1){
            if(selected()!=null)openGuide();else toast("먼저 채널을 선택하세요");
            return;
        }
        if(railIndex==groups.size()+2){openSettings();return;}
        grid(groups.get(railIndex-2),selected());
    }
    Channel featured(){
        return homeChannels.isEmpty()?null:homeChannels.get(homeIndex);
    }
    int homeFirst(){return Math.max(0,Math.min(homeIndex-2,homeChannels.size()-5));}
    void home(Channel preferred){
        stopVideo();homeLevel=1;menuIndex=0;topIndex=0;item=0;cursor=0;homeIndex=0;
        homeChannels.clear();
        LinkedHashSet<Channel> lineup=new LinkedHashSet<>();
        if(preferred!=null&&channels.contains(preferred))lineup.add(preferred);
        for(Channel c:channels)if(favorites.contains(c.key))lineup.add(c);
        if(!customList){
            for(String no:new String[]{"5","7","11","73","986","0","55","9","75","25","120","977"})
                for(Channel c:channels)if(no.equals(c.number))lineup.add(c);
        }
        for(Channel c:channels)if(isTv(c))lineup.add(c);
        if(lineup.isEmpty())lineup.addAll(channels);
        homeChannels.addAll(lineup);mode=HOME;render();
    }
    void heroShift(int delta){
        int n=homeChannels.size();
        if(n>0)homeIndex=(homeIndex+delta%n+n)%n;
        render();
    }
    void openHomeAction(int action){
        if(action==0){homeLevel=1;item=0;render();}
        else if(action==1)grid(ALL,featured());
        else if(action==2)grid(FAV,featured());
        else if(action==3)search();
        else if(action==4)openSettings();
    }
    void search(){
        android.widget.EditText field=new android.widget.EditText(this);
        field.setSingleLine(true);field.setText(query);field.selectAll();
        field.setHint("채널명, 번호, 방송 제목");
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        android.app.AlertDialog dialog=new android.app.AlertDialog.Builder(this)
            .setTitle("채널 검색").setView(field).setPositiveButton("검색",null).setNegativeButton("취소",null).create();
        dialog.setOnShowListener(d->{
            View ok=dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE);
            ok.setOnClickListener(v->{
                String text=field.getText().toString().trim();
                String key=simplify(text);if(key.isEmpty()){field.setError("검색어를 입력하세요");return;}
                matches.clear();long now=System.currentTimeMillis();
                for(Channel c:channels){
                    Guide.Program cur=guide.current(c,now);
                    if(simplify(c.name).contains(key)||key.equals(c.number)||(cur!=null&&simplify(cur.title).contains(key)))matches.add(c);
                }
                if(matches.isEmpty()){field.setError("일치하는 채널이 없습니다");return;}
                query=text;dialog.dismiss();grid(RESULTS,null);
            });
            field.setOnEditorActionListener((v,id,e)->{ok.performClick();return true;});
        });
        dialog.show();field.requestFocus();
    }
    private static String simplify(String s){return s.replace(" ","").toLowerCase(Locale.ROOT);}
    long at(){return Math.max(System.currentTimeMillis(),cursor);}
    Guide.Program focusProgram(){return selected()==null?null:guide.current(selected(),at());}
    void seek(boolean next){
        Channel ch=selected();long t=at(),now=System.currentTimeMillis();
        if(ch==null){genres();return;}
        if(next){
            Guide.Program p=guide.next(ch,t);
            if(p==null){toast("이후 편성 정보가 없습니다");return;}
            cursor=p.start;
        }else{
            Guide.Program p=guide.current(ch,t);
            if(cursor<=now||p!=null&&p.start<=now){
                cursor=0;if(mode==WATCH)miniAction=-1;else genres();
            }else{
                long target=p==null?t:p.start;
                cursor=0;
                for(Guide.Program candidate:guide.programs(ch)){
                    if(candidate.start>=target)break;
                    if(candidate.end>now)cursor=Math.max(now,candidate.start);
                }
            }
        }
        render();
    }
    String alarmKey(Channel c,Guide.Program p){return c.key+"@"+p.start;}
    boolean reserved(Channel c,Guide.Program p){return p!=null&&alarms.containsKey(alarmKey(c,p));}
    void programAction(Channel c,Guide.Program p){
        if(c==null){genres();return;}
        if(p!=null&&p.start>System.currentTimeMillis()){
            String key=alarmKey(c,p);
            if(alarms.remove(key)!=null){
                prefs.edit().remove("alarm:"+key).apply();toast("시청 알림을 취소했습니다");
            }else{
                alarms.put(key,p.start);prefs.edit().putLong("alarm:"+key,p.start).apply();
                toast("시청 알림 등록  ·  앱을 사용하는 동안 알려드립니다");
            }
        }else play(c);
    }
    void checkAlarms(){
        if(loading||!active||alarms.isEmpty())return;
        long now=System.currentTimeMillis();
        Iterator<Map.Entry<String,Long>> it=alarms.entrySet().iterator();
        while(it.hasNext()){
            Map.Entry<String,Long> entry=it.next();
            long start=entry.getValue();if(now<start)continue;
            it.remove();prefs.edit().remove("alarm:"+entry.getKey()).apply();
            if(now-start<60000L)for(Channel c:channels)if(entry.getKey().equals(c.key+"@"+start)){
                Guide.Program t=guide.current(c,start);
                toast(c.number+" "+c.name+"   ·   "+(t==null?"방송을 시작합니다":t.title+" 시작"));
                ui.removeCallbacks(hideNote);ui.postDelayed(hideNote,9500);break;
            }
        }
    }
    void tuneNumber(){
        String number=digits;clearDigits();
        if(number.isEmpty())return;
        for(Channel c:channels)if(c.number.equals(number)||(!c.number.isEmpty()&&c.number.replaceFirst("^0+(?!$)","").equals(number.replaceFirst("^0+(?!$)","")))){play(c);return;}
        toast(number+"번은 목록에 없습니다");
    }
    void previous(){if(lastChannel!=null)play(lastChannel);else toast("이전 채널이 없습니다");}
    void channel(int offset){
        if(mode==WATCH)syncPlaying();
        if(mode==HOME&&featured()!=null)selectGroup(isTv(featured())?ALL:featured().group,featured());
        if(shown.isEmpty())return;
        adjust(index+offset);play(selected());
    }
    void choose(int request){
        try{
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),request);
        }catch(ActivityNotFoundException e){toast("이 기기에 파일 선택기가 없습니다");}
    }
    @Override protected void onActivityResult(int request,int result, Intent data){
        super.onActivityResult(request,result,data);
        if(result!=RESULT_OK||data==null||data.getData()==null||(request!=OPEN_LIST&&request!=OPEN_GUIDE))return;
        Uri uri=data.getData();
        boolean list=request==OPEN_LIST;
        status=list?"채널 목록을 확인하는 중":"편성표를 확인하는 중";loading=true;render();
        local.execute(()->{
            File target=new File(getFilesDir(),list?"mine.m3u":"mine.xml");
            File temp=new File(getFilesDir(),"import.tmp");
            try{
                try(InputStream src=getContentResolver().openInputStream(uri);
                    FileOutputStream out=new FileOutputStream(temp)){
                    if(src==null)throw new IOException();
                    byte[] buf=new byte[32768];int size=0,n;
                    while((n=src.read(buf))!=-1){
                        size+=n;
                        if(size>(list?4194304:33554432))throw new IOException();
                        out.write(buf,0,n);
                    }
                }
                try(FileInputStream check=new FileInputStream(temp)){
                    if(list?Listings.playlist(check).isEmpty():Listings.xmltv(check).size()==0)throw new IOException();
                }
                android.system.Os.rename(temp.getPath(),target.getPath());
                prefs.edit().putBoolean(list?"myList":"myGuide",true).apply();
                ui.post(()->{if(!isDestroyed())load();});
            }catch(Exception e){
                temp.delete();
                ui.post(()->{loading=false;status="";toast(list?"M3U 파일을 확인하세요 (최대 4MB)":"XMLTV 파일을 확인하세요 (최대 32MB)");});
            }
        });
    }
    void settingAction(){
        switch(item){
            case 0:refresh(true);break;
            case 1:
                auto=!auto;prefs.edit().putBoolean("auto",auto).apply();
                if(auto)checkRefresh();
                render();break;
            case 2:choose(OPEN_LIST);break;
            case 3:choose(OPEN_GUIDE);break;
            case 4:
                prefs.edit().putBoolean("myList",false).putBoolean("myGuide",false).apply();
                load();break;
            case 5:
                bannerSeconds=bannerSeconds==5?3:bannerSeconds==3?0:5;
                prefs.edit().putInt("banner",bannerSeconds).apply();render();break;
            case 6:
                thumbnails=!thumbnails;
                prefs.edit().putBoolean("thumbnails",thumbnails).apply();
                if(!thumbnails)frames.clear();
                render();break;
            case 7:backToMenu();break;
        }
    }
    void activate(){
        if(loading)return;
        if(channels.isEmpty()){load();return;}
        if(mode==SETTINGS){settingAction();return;}
        if(mode==HOME){
            if(homeLevel==3)openHomeAction(menuIndex);
            else if(homeLevel==0)openHomeAction(new int[]{3,1,2,4}[topIndex]);
            else if(homeLevel==1&&item>0)openHomeAction(item);
            else {Channel c=featured();if(c!=null){selectGroup(isTv(c)?ALL:c.group,c);play(c);}}
        }else if(mode==RAIL)chooseGenre();
        else if(mode==WATCH){
            if("error".equals(phase)&&!mini){startVideo();return;}
            if(!mini){miniGuide();return;}
            if(miniAction<0){
                boolean setup=miniAction==-2;toGrid();if(setup)openSettings();return;
            }
            Guide.Program p=focusProgram();
            if(selected()==playing&&(p==null||p.start<=System.currentTimeMillis()))closeMini();
            else {touchMini();programAction(selected(),p);}
        }else if(mode==GUIDE)programAction(selected(),programs.isEmpty()?null:programs.get(showIndex));
        else programAction(selected(),focusProgram());
    }
    void backToMenu(){
        mode=returnMode;item=0;
        if(mode==HOME)homeLevel=1;
        render();
    }
    void back(){
        long tick=SystemClock.elapsedRealtime();
        if(tick-lastBackHandled<220)return;
        lastBackHandled=tick;
        if(!digits.isEmpty()){clearDigits();render();return;}
        if(loading){finish();return;}
        if(mode==SETTINGS){backToMenu();return;}
        if(mode==GUIDE){closeGuide();return;}
        if(mode==RAIL){mode=LIST;render();return;}
        if(mode==WATCH){if(mini)closeMini();else{syncPlaying();toGrid();}return;}
        if(mode==LIST){
            if(cursor>System.currentTimeMillis()){cursor=0;render();return;}
            if(videoActive&&!"error".equals(phase)){returnToVideo();return;}
            home(selected());return;
        }
        if(mode==HOME&&(homeLevel!=1||item!=0)){homeLevel=1;item=0;render();return;}
        if(nextBack>tick)finish();
        else {nextBack=tick+2300;toast("뒤로 버튼을 한 번 더 누르면 종료됩니다");}
    }
    void navigate(int move){
        int step=move>0?1:-1;
        if(mode==HOME){
            if(homeLevel==3)menuIndex=(menuIndex+step+MENU.length)%MENU.length;
            else homeLevel=Math.max(0,Math.min(2,homeLevel+step));
        }else if(mode==RAIL){
            int n=groups.size()+3;railIndex=(railIndex+move%n+n)%n;
        }else if(mode==LIST)adjust(index+move);
        else if(mode==WATCH){
            if(!mini)channel(-move);
            else {
                if(miniAction<0)miniAction=miniAction==-1?-2:-1;
                else adjust(index-move);
                touchMini();
            }
        }else if(mode==GUIDE)showIndex=Math.max(0,Math.min(programs.size()-1,showIndex+move));
        else if(mode==SETTINGS)item=Math.max(0,Math.min(OPTIONS.length-1,item+move));
        render();
    }
    void sideways(boolean right){
        int step=right?1:-1;
        if(mode==HOME){
            if(homeLevel==3){if(right){homeLevel=1;item=0;}}
            else if(!right&&((homeLevel==1&&item==0)||(homeLevel==0&&topIndex==0)||(homeLevel==2&&homeIndex==0))){
                homeLevel=3;menuIndex=0;
            }else if(homeLevel==1)item=Math.max(0,Math.min(2,item+step));
            else if(homeLevel==0)topIndex=Math.max(0,Math.min(3,topIndex+step));
            else heroShift(step);
        }else if(mode==WATCH){
            if(!mini){if(right)miniGuide();else{syncPlaying();toGrid();}}
            else{
                if(miniAction<0){if(right)miniAction=0;else {toGrid();return;}}
                else seek(right);
                touchMini();
            }
        }else if(mode==LIST)seek(right);
        else if(mode==RAIL){if(right)chooseGenre();else{mode=LIST;render();}}
        else if(mode==GUIDE){if(right)favorite();else closeGuide();}
        else if(mode==SETTINGS){if(right)settingAction();else backToMenu();}
        render();
    }
    @Override public boolean dispatchKeyEvent(KeyEvent e){
        int k=e.getKeyCode();boolean down=e.getAction()==KeyEvent.ACTION_DOWN;
        boolean ok=k==23||k==66||k==160||k==96;
        if(ok){
            if(down && e.getRepeatCount()==0){
                okDown=true;held=false;
                if(!loading&&digits.isEmpty())ui.postDelayed(longHold,650);
            }else if(e.getAction()==KeyEvent.ACTION_UP){
                boolean tap=okDown&&!held&&!e.isCanceled();cancelHold();
                if(tap){if(!digits.isEmpty())tuneNumber();else activate();}
            }
            return true;
        }
        if(k==KeyEvent.KEYCODE_BACK && Build.VERSION.SDK_INT>=33)return super.dispatchKeyEvent(e);
        if(k==KeyEvent.KEYCODE_BACK||k==KeyEvent.KEYCODE_ESCAPE||k==KeyEvent.KEYCODE_BUTTON_B){
            if(down&&e.getRepeatCount()==0)back();return true;
        }
        if(!down||loading||channels.isEmpty())return super.dispatchKeyEvent(e);
        if(k==KeyEvent.KEYCODE_CHANNEL_UP||k==KeyEvent.KEYCODE_CHANNEL_DOWN||
                mode==WATCH&&!mini&&(k==KeyEvent.KEYCODE_DPAD_UP||k==KeyEvent.KEYCODE_DPAD_DOWN)){
            long when=e.getEventTime();
            if(e.getRepeatCount()>0&&when-lastChannelKey<200)return true;
            lastChannelKey=when;
        }
        int digit=(k>=7&&k<=16)?k-7:(k>=144&&k<=153)?k-144:-1;
        if(digit>=0){
            if(e.getRepeatCount()==0){
                if(digits.length()>=6)digits="";
                digits+=digit;ui.removeCallbacks(enterNumber);ui.postDelayed(enterNumber,1450);render();
            }
            return true;
        }
        if(e.getRepeatCount()>0&&(k==KeyEvent.KEYCODE_DPAD_LEFT||k==KeyEvent.KEYCODE_DPAD_RIGHT||
                k==KeyEvent.KEYCODE_GUIDE||k==KeyEvent.KEYCODE_MENU||k==KeyEvent.KEYCODE_INFO))return true;
        clearDigits();
        switch(k){
            case KeyEvent.KEYCODE_DPAD_UP:navigate(-1);break;
            case KeyEvent.KEYCODE_DPAD_DOWN:navigate(1);break;
            case KeyEvent.KEYCODE_DPAD_LEFT:sideways(false);break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:sideways(true);break;
            case KeyEvent.KEYCODE_CHANNEL_UP: case KeyEvent.KEYCODE_MEDIA_NEXT:channel(1);break;
            case KeyEvent.KEYCODE_CHANNEL_DOWN:case KeyEvent.KEYCODE_MEDIA_PREVIOUS:channel(-1);break;
            case KeyEvent.KEYCODE_SEARCH:
                if(mode==WATCH){syncPlaying();toGrid();}
                search();break;
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
            case KeyEvent.KEYCODE_PAGE_DOWN:if(mode==HOME)heroShift(5);else navigate(5);break;
            case KeyEvent.KEYCODE_MEDIA_REWIND:
            case KeyEvent.KEYCODE_PAGE_UP:if(mode==HOME)heroShift(-5);else navigate(-5);break;
            case KeyEvent.KEYCODE_LAST_CHANNEL:previous();break;
            case KeyEvent.KEYCODE_MENU:
                if(mode==SETTINGS)backToMenu();
                else{if(mode==WATCH){syncPlaying();toGrid();}openSettings();}break;
            case KeyEvent.KEYCODE_GUIDE:
                if(mode==HOME)grid(ALL,featured());
                else if(mode==WATCH){syncPlaying();toGrid();}
                else if(mode==LIST&&videoActive)returnToVideo();
                else toGrid();
                break;
            case KeyEvent.KEYCODE_INFO:
                if(mode==WATCH&&!mini)miniGuide();
                else if(mode==GUIDE)closeGuide();
                else if(mode!=SETTINGS){if(mode==HOME)grid(ALL,featured());if(mode==WATCH)toGridKeepingTime();openGuide();}
                break;
            case KeyEvent.KEYCODE_PROG_YELLOW:case KeyEvent.KEYCODE_STAR:case KeyEvent.KEYCODE_BOOKMARK:favorite();break;
            case KeyEvent.KEYCODE_MEDIA_PLAY:case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:activate();break;
            default:return super.dispatchKeyEvent(e);
        }
        return true;
    }
}
