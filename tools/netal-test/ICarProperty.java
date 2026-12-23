package android.car.hardware.property;
import android.car.hardware.CarPropertyValue;
public class ICarProperty {
 public CarPropertyValue last;
 public CarPropertyValue getProperty(int id,int area){return last!=null && id==last.id && area==last.area ? last:null;}
 public void setProperty(CarPropertyValue value){last=value;}
 public void setProperty(CarPropertyValue value, ICarPropertyEventListener listener){last=value;}
}
