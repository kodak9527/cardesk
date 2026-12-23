package android.car.hardware;
public class CarPropertyValue {
 public int id, area, status;
 public Object value;
 public CarPropertyValue(int id,int area,Object value){this.id=id;this.area=area;this.value=value;}
 public int getStatus(){return status;}
 public Object getValue(){return value;}
}
