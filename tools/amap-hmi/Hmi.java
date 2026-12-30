package com.cardesk.hmi;

import android.content.*;
import android.location.*;
import android.os.*;
import android.util.Log;
import java.util.concurrent.ConcurrentHashMap;

public final class Hmi implements ServiceConnection {
    private static final String TAG="CardeskHmi";
    private static final String ROOT="com.hozonauto.maplibs.INavi";
    private static final String INFO="com.hozonauto.maplibs.navinfo.INavInfoService";
    private static final ConcurrentHashMap<LocationListener,Handler> sinks=new ConcurrentHashMap<>();
    private static Hmi instance;
    private final Context ctx;
    private final Handler worker;
    private volatile IBinder info;
    private volatile boolean bound;
    private long bindingAt,previousAt,anchorAt,stillAt,lastDiag,lastDelivered;
    private Location previous,still,anchor,pure;
    private long pureAt;
    private int moving;

    private Hmi(Context c){
        ctx=c;
        HandlerThread thread=new HandlerThread(TAG);
        thread.start();
        worker=new Handler(thread.getLooper());
        worker.post(this::tick);
        Log.i(TAG,"worker started");
    }
    public static synchronized void init(Context c){
        try{
            if(instance==null){
                Context app=c.getApplicationContext();
                instance=new Hmi(app!=null?app:c);
            }
        }catch(RuntimeException e){Log.w(TAG,"init",e);}
    }
    public static void add(String provider,LocationListener listener,Looper looper){
        if(!"gps".equals(provider)||listener==null)return;
        if(looper==null)looper=Looper.myLooper();
        if(looper!=null){sinks.put(listener,new Handler(looper));Log.i(TAG,"GPS listener attached sinks="+sinks.size());}
    }
    public static void remove(LocationListener listener){
        if(listener!=null&&sinks.remove(listener)!=null)Log.i(TAG,"GPS listener detached sinks="+sinks.size());
    }
    public void onServiceConnected(ComponentName name,IBinder b){
        Log.i(TAG,"service connected");
        worker.post(()->{
            try{
                if(!bound){Log.w(TAG,"late connect ignored");return;}
                read(b,true);
            }catch(Exception e){Log.w(TAG,"root read failed",e);disconnect();}
        });
    }
    public void onServiceDisconnected(ComponentName name){worker.post(this::disconnect);}
    public void onBindingDied(ComponentName name){worker.post(this::disconnect);}
    private void disconnect(){
        if(bound)try{ctx.unbindService(this);}catch(Exception ignored){}
        bound=false;info=null;previous=still=anchor=pure=null;moving=0;
        Log.i(TAG,"disconnected");
    }
    private Location read(IBinder b,boolean root)throws Exception{
        Parcel p=Parcel.obtain(),r=Parcel.obtain();
        try{
            String desc=root?ROOT:INFO;
            String actual=b.getInterfaceDescriptor();
            if(!desc.equals(actual)){
                Log.w(TAG,"descriptor mismatch want="+desc+" got="+actual);
                return null;
            }
            p.writeInterfaceToken(desc);
            if(root)p.writeString("info");
            if(!b.transact(root?1:4,p,r,0)){Log.w(TAG,"transact refused");return null;}
            r.readException();
            if(root){info=r.readStrongBinder();Log.i(TAG,"info connected="+(info!=null));}
            else if(r.readInt()!=0){
                double x=r.readDouble(),y=r.readDouble();
                if(x>72&&x<138&&y>1&&y<56){
                    double[] w=Coords.inverse(y,x);
                    Location l=new Location("gps");l.setLatitude(w[0]);l.setLongitude(w[1]);return l;
                }
                Log.w(TAG,"implausible coordinate "+x+","+y);
            }
            return null;
        }catch(Exception e){Log.w(TAG,"read failed",e);throw e;}
        finally{p.recycle();r.recycle();}
    }
    private void tick(){
        try{
            long now=SystemClock.elapsedRealtime();

            // 1. 始终保持与原厂导航服务的连接，与 GPS 开关、监听器数量无关。
            if(info==null&&now-bindingAt>5000){
                if(bound)disconnect();
                bindingAt=now;
                try{
                    bound=ctx.bindService(new Intent("com.hozoauto.map.remote").setClassName(
                        "com.hozonauto.launcher","com.neta.auto.service.remote.NaviService"),this,Context.BIND_AUTO_CREATE);
                }catch(Exception e){Log.w(TAG,"bind failed",e);bound=false;}
                Log.i(TAG,"bind attempt result="+bound);
            }

            // 2. 系统定位仅作为主数据源和时效判断依据，不参与连接决策。
            LocationManager lm=(LocationManager)ctx.getSystemService(Context.LOCATION_SERVICE);
            boolean providerOn=false;
            try{providerOn=lm!=null&&lm.isProviderEnabled("gps");}catch(Exception ignored){}
            Location g=null;
            if(providerOn){
                try{g=lm.getLastKnownLocation("gps");}catch(Exception ignored){}
            }
            Location h=null;
            if(info!=null){
                try{h=read(info,false);}catch(Exception e){disconnect();}
            }

            long t=SystemClock.elapsedRealtime();
            boolean gpsPresent=g!=null;
            long age=gpsPresent?t-g.getElapsedRealtimeNanos()/1000000:Long.MAX_VALUE;
            float gap=gpsPresent&&h!=null?h.distanceTo(g):Float.MAX_VALUE;

            if(t-lastDiag>10000){
                lastDiag=t;
                Log.i(TAG,"diag sinks="+sinks.size()+" bound="+bound+" info="+(info!=null)
                        +" gpsOn="+providerOn+" gpsFix="+gpsPresent+" hmi="+(h!=null)
                        +" age="+(gpsPresent?String.valueOf(age):"none")
                        +" gap="+(gap==Float.MAX_VALUE?"none":String.valueOf((int)gap))
                        +" moving="+moving+" anchor="+(anchor!=null)+" pure="+(pure!=null));
            }

            if(h==null||sinks.isEmpty())return;
            if(t-now>700||previous==null||t-previousAt>2500){
                previous=t-now>700?null:h;previousAt=t;moving=0;still=null;anchor=null;pure=null;
                return;
            }
            Location old=previous;float step=old.distanceTo(h);
            long dt=t-previousAt;previous=h;previousAt=t;
            if(dt<700||step>55*dt/1000f){moving=0;anchor=null;pure=null;return;}
            moving=step>=1?moving+1:0;
            if(gpsPresent&&(g.isFromMockProvider()||age<0)){anchor=null;pure=null;return;}
            if(gpsPresent&&(still==null||still.distanceTo(g)>2)){still=g;stillAt=t;}

            // 3. 可信基准有两种来源：
            //    GPS 校验锚点：系统定位新鲜且与原厂坐标差距 < 25m，证明坐标系换算一致。
            //    原厂自洽锚点：系统定位完全没有数据（重启后缓存清空、地库无解），
            //                  无法与系统坐标比对，改用原厂坐标自身的运动一致性判断。
            if(gpsPresent&&age<2000&&gap<25&&g.hasAccuracy()&&g.getAccuracy()<35){
                anchor=h;anchorAt=t;pure=null;
            }else if(!gpsPresent&&pure==null){
                pure=h;pureAt=t;
            }

            Location base;long baseAt;
            if(anchor!=null){base=anchor;baseAt=anchorAt;}
            else if(pure!=null){base=pure;baseAt=pureAt;}
            else return;
            if(t-baseAt>300000){anchor=null;pure=null;return;}
            if(moving<2)return;
            boolean frozen=gpsPresent&&still!=null&&t-stillAt>4000&&gap>30;
            if(gpsPresent&&age<3000&&!frozen)return;
            if(base.distanceTo(h)>30*(t-baseAt)/1000f+50)return;

            h.setTime(System.currentTimeMillis());h.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());
            h.setAccuracy(30f);
            if(step>=3){h.setSpeed(step*1000f/dt);h.setBearing(old.bearingTo(h));}
            final long stamp=t;
            final Location payload=new Location(h);
            sinks.forEach((listener,handler)->handler.post(()->{
                if(sinks.get(listener)!=handler||SystemClock.elapsedRealtime()-stamp>1200)return;
                try{
                    listener.onLocationChanged(new Location(payload));
                    if(stamp-lastDelivered>5000){lastDelivered=stamp;Log.i(TAG,"HMI listener delivered");}
                }catch(RuntimeException e){Log.w(TAG,"listener rejected",e);}
            }));
        }catch(Exception e){Log.w(TAG,"source unavailable",e);disconnect();}
        finally{worker.postDelayed(this::tick,1000);}
    }
}
