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
    private Location previous,still,anchor;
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
        bound=false;info=null;previous=still=anchor=null;moving=0;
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
            long age=g==null?Long.MAX_VALUE:t-g.getElapsedRealtimeNanos()/1000000;
            float gap=g==null||h==null?Float.MAX_VALUE:h.distanceTo(g);

            if(t-lastDiag>10000){
                lastDiag=t;
                Log.i(TAG,"diag sinks="+sinks.size()+" bound="+bound+" info="+(info!=null)
                        +" gpsOn="+providerOn+" hmi="+(h!=null)+" age="+age+" gap="+(int)gap+" moving="+moving);
            }

            if(h==null||sinks.isEmpty())return;
            if(t-now>700||previous==null||t-previousAt>2500){
                previous=t-now>700?null:h;previousAt=t;moving=0;still=null;anchor=null;
                return;
            }
            Location old=previous;float step=old.distanceTo(h);
            long dt=t-previousAt;previous=h;previousAt=t;
            if(dt<700||step>55*dt/1000f){moving=0;anchor=null;return;}
            moving=step>=1?moving+1:0;
            if(g!=null&&(g.isFromMockProvider()||age<0)){anchor=null;return;}
            if(g!=null&&(still==null||still.distanceTo(g)>2)){still=g;stillAt=t;}
            if(age<2000&&gap<25&&g.hasAccuracy()&&g.getAccuracy()<35){anchor=h;anchorAt=t;}
            if(anchor==null||t-anchorAt>300000||moving<2)return;
            boolean frozen=still!=null&&t-stillAt>4000&&gap>30;
            if(age<3000&&!frozen)return;
            if(anchor.distanceTo(h)>30*(t-anchorAt)/1000f+50)return;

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
