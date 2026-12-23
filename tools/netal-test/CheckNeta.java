import android.car.hardware.property.ICarProperty;
import android.car.hardware.CarPropertyValue;
import com.cardesk.launcher.vehicle.*;
class CheckNeta {
 public static void main(String[] args) throws Exception {
  NetaLGateway gw=new NetaLGateway(new android.content.Context());
  ICarProperty mock=new ICarProperty();
  var f=gw.getClass().getDeclaredField("service"); f.setAccessible(true); f.set(gw,mock);
  f=gw.getClass().getDeclaredField("active"); f.setAccessible(true); f.set(gw,true);
  for(int i=0;i<=6;i++){
   mock.last=new CarPropertyValue(557844012,0,i);
   assert (i==0 || i==6) ? gw.gear()==null : gw.gear()==" PRNDS".charAt(i);
  }
  mock.last=new CarPropertyValue(289408000,0,4);
  assert gw.gear()=='P';
  mock.last=new CarPropertyValue(289408000,0,8);
  assert gw.gear()=='D';
  mock.last=new CarPropertyValue(291504647,0,10f);
  assert gw.speed()==36;
  mock.last=new CarPropertyValue(291504904,0,123000f);
  assert gw.rangeKm()==null; // A single generic value is not the EREV combined range.
  for(int i=0;i<7;i++){
   int mode=HvacIds.BLOWING_FACE+i;
   assert gw.setHvac(HvacIds.BLOWING,1,mode);
   assert mock.last.id==557843746 && mock.last.area==0 && mock.last.value.equals(new int[]{1,2,4,3,5,6,7}[i]);
   assert gw.readValue(HvacIds.BLOWING,1)==mode;
  }
  assert gw.setTemp(4,22.5f) && mock.last.id==627049759 && mock.last.area==4;
  assert gw.readValue(HvacIds.TEMP,4)==45;
  assert !gw.setTemp(2,22.5f) && !gw.setTemp(4,55f);
  assert gw.setDefrost(HvacIds.DEFROST_REAR,true) && mock.last.area==2 && mock.last.id==591398169;
  assert !gw.setHvac(557843792,0,1);
  mock.last.status=1;
  assert gw.readValue(HvacIds.DEFROST_REAR,1)==null;
  String[] rows = {
   "lastEvent:Property:0x21400633,status: 0,timestamp:1,zone:0x0,floatValues: [],int32Values: [160]",
   "lastEvent:Property:0x21600601,status: 0,timestamp:2,zone:0x0,floatValues: [274.0],int32Values: []",
   "lastEvent:Property:0x21400f92,status: 0,timestamp:3,zone:0x0,floatValues: [],int32Values: [31]",
   "lastEvent:Property:0x21600658,status: 0,timestamp:4,zone:0x0,floatValues: [31008.3],int32Values: []",
   "lastEvent:Property:0x216009ee,status: 0,timestamp:5,zone:0x0,floatValues: [53.0],int32Values: []"
  };
  var energy=NetaEnergy.Companion.parse(kotlin.sequences.SequencesKt.sequenceOf(rows));
  assert energy.getTotalKm()==434 && energy.getFuelPct()==31 && energy.getOdometer()==31008;
  assert energy.getBatteryPct()==null;
  String soc=rows[4].replace("216009ee","21600620").replace("53.0","53.2");
  assert NetaEnergy.Companion.parse(kotlin.sequences.SequencesKt.sequenceOf(soc)).getBatteryPct()==53;
  assert NetaEnergy.Companion.parse(kotlin.sequences.SequencesKt.sequenceOf(soc.replace("53.2","101.0"))).getBatteryPct()==null;
  assert NetaEnergy.Companion.parse(kotlin.sequences.SequencesKt.sequenceOf(rows[0],rows[1].replace("status: 0","status: 2"))).getTotalKm()==null;
  gw.disconnect();
  System.out.println("NetaL JVM checks passed");
 }
}
