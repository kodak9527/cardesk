package com.cardesk.navcheck;
import android.app.*;
import android.os.*;
import android.content.*;
import android.location.*;
import java.io.*;

public class Probe extends Service implements ServiceConnection {
    static final String BASE="com.hozonauto.maplibs.", INFO=BASE+"navinfo.INavInfoService";
    final Handler main=new Handler(Looper.getMainLooper());
    volatile IBinder info;
    boolean bound;
    volatile int events;
    long start, deadline;
    PrintWriter out;
    HandlerThread worker;
    Handler work;
    Location prev, gpsPrev;
    LocationManager lm;
    public IBinder onBind(Intent i){return null;}
    public int onStartCommand(Intent i,int flags,int id){
        if(worker!=null)return START_NOT_STICKY;
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("test","导航路测",NotificationManager.IMPORTANCE_LOW));
        startForeground(1,new Notification.Builder(this,"test").setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("导航路测中").setContentText("只记录位置变化和数据时效，限时自动停止").build());
        start=SystemClock.elapsedRealtime();
        deadline=start+1000L*Math.max(5,Math.min(1800,i.getIntExtra("seconds",900)));
        try{
            out=new PrintWriter(openFileOutput("samples.csv",MODE_PRIVATE),true);
            out.println("elapsed_ms,hmi_step_m,events,gps_age_ms,gps_step_m,gap_unaligned_m");
        }catch(IOException e){stopSelf();return START_NOT_STICKY;}
        lm=getSystemService(LocationManager.class);
        worker=new HandlerThread("navcheck");worker.start();work=new Handler(worker.getLooper());
        bindHmi();
        work.post(this::sample);
        main.postDelayed(()->stopSelf(),deadline-start);
        return START_NOT_STICKY;
    }
    void bindHmi(){
        if(!bound)try{
            bound=bindService(new Intent("com.hozoauto.map.remote").setClassName("com.hozonauto.launcher",
                "com.neta.auto.service.remote.NaviService"),this,0);
        }catch(SecurityException ignored){}
        if(!bound)main.postDelayed(this::bindHmi,5000);
    }
    public void onServiceDisconnected(ComponentName n){info=null;}
    public void onServiceConnected(ComponentName n,IBinder b){
        work.post(()->{try{call(b,1,true);call(info,1,false);}catch(Exception ignored){}});
    }
    Binder listener=new Binder(){
        protected boolean onTransact(int c,Parcel p,Parcel r,int flags)throws RemoteException{
            if(c<1||c>7)return super.onTransact(c,p,r,flags);
            p.enforceInterface(BASE+"navinfo.INavInfoListener");
            if(c==6&&p.readInt()!=0)events++;
            if(r!=null)r.writeNoException();
            return true;
        }
    };
    Location call(IBinder b,int code,boolean root)throws Exception{
        Parcel p=Parcel.obtain(),r=Parcel.obtain();
        try{
            String desc=root?BASE+"INavi":INFO;
            if(!desc.equals(b.getInterfaceDescriptor()))throw new IOException("descriptor");
            p.writeInterfaceToken(desc);
            if(root)p.writeString("info");else if(code!=4)p.writeStrongBinder(listener);
            if(!b.transact(code,p,r,0))throw new IOException("unsupported");
            r.readException();
            if(root)info=r.readStrongBinder();
            else if(code==4&&r.readInt()!=0){
                double x=r.readDouble(),y=r.readDouble();
                if(Math.abs(x)<=180&&Math.abs(y)<=90&&(x!=0||y!=0)){
                    Location l=new Location("hmi");l.setLongitude(x);l.setLatitude(y);return l;
                }
            }
            return null;
        }finally{p.recycle();r.recycle();}
    }
    static long distance(Location a,Location b){return a==null||b==null?-1:Math.round(a.distanceTo(b));}
    void sample(){
        if(SystemClock.elapsedRealtime()>=deadline){stopSelf();return;}
        Location h=null,g=null;
        try{if(info!=null)h=call(info,4,false);}catch(Exception ignored){}
        try{g=lm.getLastKnownLocation("gps");}catch(Exception ignored){}
        long now=SystemClock.elapsedRealtime();
        out.println((now-start)+","+distance(prev,h)+","+events+","+
            (g==null?-1:now-g.getElapsedRealtimeNanos()/1000000L)+","+distance(gpsPrev,g)+","+distance(h,g));
        prev=h;gpsPrev=g;
        work.postDelayed(this::sample,1000);
    }
    public void onDestroy(){
        main.removeCallbacksAndMessages(null);
        if(work!=null){
            work.removeCallbacksAndMessages(null);
            work.post(()->{
                try{if(info!=null)call(info,2,false);}catch(Exception ignored){}
                out.close();worker.quitSafely();
            });
        }
        if(bound)unbindService(this);
        super.onDestroy();
    }
}
