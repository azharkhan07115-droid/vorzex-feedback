package com.axiom.camera;

import android.Manifest;
import android.app.ActivityManager;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.hardware.camera2.*;
import android.hardware.camera2.params.*;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.Size;
import android.view.*;
import io.flutter.embedding.android.FlutterActivity;
import io.flutter.embedding.engine.FlutterEngine;
import io.flutter.plugin.common.*;
import io.flutter.plugin.platform.*;
import java.io.*;
import java.nio.*;
import java.util.*;
import static android.hardware.camera2.CameraCharacteristics.*;

public class MainActivity extends FlutterActivity {
 static {System.loadLibrary("axiom");}
 static native boolean render(Bitmap bitmap,ByteBuffer raw,int pitch,float[] metadata,int[] curve);
 final HandlerThread thread=new HandlerThread("AxiomCapture");
 Handler worker;
 MethodChannel bridge;
 @Override public boolean dispatchKeyEvent(KeyEvent event){
  if(bridge!=null && event.getKeyCode()==KeyEvent.KEYCODE_CAMERA){
   if(event.getAction()==KeyEvent.ACTION_UP) bridge.invokeMethod("shutter",null);
   return true;
  }
  return super.dispatchKeyEvent(event);
 }

 SurfaceTexture texture;
 Surface preview;
 CameraDevice camera;
 CameraCaptureSession session;
 CaptureRequest.Builder live;
 CameraCharacteristics cc;
 ImageReader reader;
 MethodChannel.Result opening,shot;
 MethodCall options,settings;
 boolean raw,front,standardPreview;
 int generation,orientation,focusIndex;
 float zoom=1;
 Size photo;
 Image frame;
 TotalCaptureResult result;
 String id;
 static long pixels(Size s){return (long)s.getWidth()*s.getHeight();}
 static <T>T or(T x,T fallback){return x==null?fallback:x;}
 void error(MethodChannel.Result r,String message){if(r!=null)r.error("camera",message,null);}
 void fail(String msg){error(opening,msg);opening=null;closeCamera();}
 void finishShot(String msg){
  if(frame!=null)frame.close();
  frame=null;result=null;error(shot,msg);shot=null;
 }
 void closeCamera(){
  focusIndex++;generation++;finishShot("Capture interrupted");
  if(session!=null)session.close();
  if(camera!=null)camera.close();
  if(reader!=null)reader.close();
  if(preview!=null)preview.release();
  session=null;camera=null;reader=null;preview=null;
 }
 @Override public void configureFlutterEngine(FlutterEngine engine){
  super.configureFlutterEngine(engine);
  thread.start();worker=new Handler(thread.getLooper());
  engine.getPlatformViewsController().getRegistry().registerViewFactory("axiom/preview",new PlatformViewFactory(StandardMessageCodec.INSTANCE){
   public PlatformView create(Context ctx,int key,Object args){
    TextureView v=new TextureView(ctx);
    v.setSurfaceTextureListener(new TextureView.SurfaceTextureListener(){
     public void onSurfaceTextureAvailable(SurfaceTexture s,int w,int h){worker.post(()->{texture=s;start();});}
     public boolean onSurfaceTextureDestroyed(SurfaceTexture s){worker.post(()->{if(texture==s){texture=null;closeCamera();}s.release();});return false;}
     public void onSurfaceTextureUpdated(SurfaceTexture s){}
     public void onSurfaceTextureSizeChanged(SurfaceTexture s,int w,int h){}
    });
    return new PlatformView(){public View getView(){return v;}public void dispose(){}};
   }
  });
  bridge=new MethodChannel(engine.getDartExecutor().getBinaryMessenger(),"axiom/lens");bridge.setMethodCallHandler((call,r)->{
   if(call.method.equals("enhance")){
    if(picker!=null){error(r,"Photo picker already open");return;}
    picker=r;selectedCurve=call.argument("curve");
    try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"),813);}
    catch(ActivityNotFoundException e){picker=null;selectedCurve=null;error(r,"Photo picker unavailable");}
    return;
   }
   if(call.method.equals("view")){
    try{startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse((String)call.arguments),"image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));r.success(null);}
    catch(Exception e){error(r,"No viewer");}return;
   }
   worker.post(()->{
    try{
     switch(call.method){
      case "device":
       ActivityManager.MemoryInfo mem=new ActivityManager.MemoryInfo();
       getSystemService(ActivityManager.class).getMemoryInfo(mem);
       int mhz=0;
       for(File f:or(new File("/sys/devices/system/cpu").listFiles(),new File[0])){
        if(f.getName().matches("cpu[0-9]+"))try(BufferedReader br=new BufferedReader(new FileReader(new File(f,"cpufreq/cpuinfo_max_freq")))){
         mhz=Math.max(mhz,Integer.parseInt(br.readLine())/1000);
        }catch(Exception ignored){}
       }
       Runtime rt=Runtime.getRuntime();
       r.success(Map.of("ram",(int)(mem.totalMem>>20),"free",(int)(mem.availMem>>20),"heap",(int)(rt.maxMemory()>>20),"cores",rt.availableProcessors(),"mhz",mhz));break;
      case "open":
       fail("Superseded");options=call;opening=r;
       if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)
        runOnUiThread(()->requestPermissions(new String[]{Manifest.permission.CAMERA},71));
       else start();break;
      case "close":fail("Paused");r.success(null);break;
      case "focus":
       if(session==null||camera==null)throw new IOException();
       if(!Arrays.stream(cc.get(CONTROL_AF_AVAILABLE_MODES)).anyMatch(n->n==CaptureRequest.CONTROL_AF_MODE_AUTO)){
        error(r,"Fixed focus lens");break;
       }
       Rect active=cc.get(SENSOR_INFO_ACTIVE_ARRAY_SIZE);
       if(active!=null&&or(cc.get(CONTROL_MAX_REGIONS_AF),0)>0){
        double u=(double)call.argument("u"),v=(double)call.argument("v");
        if(front)u=1-u;
        double x=orientation==90?v:orientation==270?1-v:orientation==180?1-u:u;
        double y=orientation==90?1-u:orientation==270?u:orientation==180?1-v:v;
        int rad=Math.min(active.width(),active.height())/16;
        int cx=Math.max(active.left+rad,Math.min(active.right-rad,active.left+(int)(x*active.width())));
        int cy=Math.max(active.top+rad,Math.min(active.bottom-rad,active.top+(int)(y*active.height())));
        live.set(CaptureRequest.CONTROL_AF_REGIONS,new MeteringRectangle[]{new MeteringRectangle(cx-rad,cy-rad,rad*2,rad*2,999)});
       }
       if(or(cc.get(CONTROL_MAX_REGIONS_AE),0)>0 && live.get(CaptureRequest.CONTROL_AF_REGIONS)!=null)
        live.set(CaptureRequest.CONTROL_AE_REGIONS,live.get(CaptureRequest.CONTROL_AF_REGIONS));
       live.set(CaptureRequest.CONTROL_AF_MODE,CaptureRequest.CONTROL_AF_MODE_AUTO);
       live.set(CaptureRequest.CONTROL_AF_TRIGGER,CaptureRequest.CONTROL_AF_TRIGGER_START);
       session.capture(live.build(),null,worker);
       live.set(CaptureRequest.CONTROL_AF_TRIGGER,CaptureRequest.CONTROL_AF_TRIGGER_IDLE);
       session.setRepeatingRequest(live.build(),null,worker);
       int current=++focusIndex;
       worker.postDelayed(()->{
        if(current!=focusIndex||session==null)return;
        try{
         live.set(CaptureRequest.CONTROL_AF_REGIONS,null);
         live.set(CaptureRequest.CONTROL_AF_MODE,null);
         live=camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);live.addTarget(preview);continuous(live);setZoom(live);
         session.setRepeatingRequest(live.build(),null,worker);
        }catch(Exception ignored){}
       },3500);
       r.success(null);break;
      case "zoom":
       if(session==null)throw new IOException();
       zoom=((Number)call.arguments).floatValue();setZoom(live);session.setRepeatingRequest(live.build(),null,worker);r.success(null);break;
      case "shoot":capture(call,r);break;
      default:r.notImplemented();
     }
    }catch(Exception e){if(shot==r)finishShot("Capture failed");else if(opening==r)fail("Open failed");else error(r,"Camera unavailable");}
   });
  });
 }
 MethodChannel.Result picker;
 int[] selectedCurve;
 @Override protected void onActivityResult(int request,int code,Intent data){
  super.onActivityResult(request,code,data);
  if(request!=813||picker==null)return;
  MethodChannel.Result reply=picker;
  int[] lut=selectedCurve;
  picker=null;selectedCurve=null;
  if(code!=RESULT_OK||data==null||data.getData()==null){reply.success(null);return;}
  Uri source=data.getData();
  worker.post(()->{
   Bitmap b=null;
   try{
    if(!"content".equals(source.getScheme()))throw new IOException("Unsupported source");
    b=ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(),source),(decoder,info,src)->{
     decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
     decoder.setMutableRequired(true);
     decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
     int w=info.getSize().getWidth(),h=info.getSize().getHeight();
     long budget=Math.min(32000000L,Runtime.getRuntime().maxMemory()/12);
     double f=Math.min(1,Math.min(16384.0/Math.max(w,h),Math.sqrt(budget/((double)w*h))));
     if(f<1)decoder.setTargetSize(Math.max(1,(int)(w*f)),Math.max(1,(int)(h*f)));
    });
    if(b.hasAlpha())new Canvas(b).drawColor(Color.WHITE,PorterDuff.Mode.DST_OVER);
    if(!render(b,null,0,new float[19],lut))throw new IOException("Unexpected image format");
    reply.success(save(b,null,0));
   }catch(Exception|OutOfMemoryError e){
    android.util.Log.e("AxiomCam","Import failed",e);
    error(reply,"Could not enhance this image · "+e.getClass().getSimpleName());
   }finally{if(b!=null)b.recycle();}
  });
 }
 @Override public void onRequestPermissionsResult(int code,String[] p,int[] grants){
  super.onRequestPermissionsResult(code,p,grants);
  if(code==71)worker.post(()->{if(grants.length>0&&grants[0]==0)start();else fail("Allow camera access in Settings");});
 }
 void start(){
  if(texture==null||opening==null||checkSelfPermission(Manifest.permission.CAMERA)!=0)return;
  try{
   CameraManager mgr=getSystemService(CameraManager.class);
   standardPreview=false;front=Boolean.TRUE.equals(options.argument("front"));id=null;zoom=1;
   for(String key:mgr.getCameraIdList()){
    CameraCharacteristics x=mgr.getCameraCharacteristics(key);
    if(or(x.get(LENS_FACING),-1)==(front?LENS_FACING_FRONT:LENS_FACING_BACK)){cc=x;id=key;break;}
   }
   if(id==null){fail("Lens unavailable");return;}
   int token=++generation;
   worker.postDelayed(()->{if(opening!=null&&token==generation)fail("Open timed out");},12000);
   mgr.openCamera(id,new CameraDevice.StateCallback(){
    public void onOpened(CameraDevice c){if(token!=generation){c.close();return;}camera=c;configure(Boolean.TRUE.equals(options.argument("raw")));}
    public void onDisconnected(CameraDevice c){c.close();if(token==generation)fail("Disconnected");}
    public void onError(CameraDevice c,int e){onDisconnected(c);}
   },worker);
  }catch(Exception e){fail("Camera busy or unavailable");}
 }
 double scoreSize(Size s){
  double aspect=(double)s.getWidth()/s.getHeight();
  return Math.abs(Math.log(pixels(s)/12500000.0))+Math.abs(aspect-4./3)*1.5;
 }
 void continuous(CaptureRequest.Builder b){
  int[] modes=cc.get(CONTROL_AF_AVAILABLE_MODES);
  if(modes!=null && Arrays.stream(modes).anyMatch(n->n==CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE))
   b.set(CaptureRequest.CONTROL_AF_MODE,CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
 }
 void retryPreview(){
  if(reader!=null){reader.close();reader=null;}
  if(preview!=null){preview.release();preview=null;}
  if(!standardPreview){standardPreview=true;configure(raw);}
  else if(raw)configure(false);
  else fail("Unsupported preview and photo combination");
 }
 void configure(boolean preferRaw){
  try{
   StreamConfigurationMap map=cc.get(SCALER_STREAM_CONFIGURATION_MAP);
   long cap=(int)options.argument("mp")*1000000L;
   int cfa=or(cc.get(SENSOR_INFO_COLOR_FILTER_ARRANGEMENT),-1);
   raw=preferRaw&&cfa>=0&&cfa<4&&cc.get(SENSOR_BLACK_LEVEL_PATTERN)!=null&&cc.get(SENSOR_INFO_WHITE_LEVEL)!=null&&Arrays.stream(cc.get(REQUEST_AVAILABLE_CAPABILITIES)).anyMatch(n->n==REQUEST_AVAILABLE_CAPABILITIES_RAW);
   photo=null;
   for(int pass=0;pass<2&&photo==null;pass++){
    Size[] choices=map.getOutputSizes(raw?ImageFormat.RAW_SENSOR:ImageFormat.JPEG);
    if(choices!=null)for(Size s:choices)if(pixels(s)<=cap&&(photo==null||scoreSize(s)<scoreSize(photo)))photo=s;
    if(photo==null)raw=false;
   }
   if(photo==null){fail("Insufficient available memory");return;}
   Size[] sizes=map.getOutputSizes(SurfaceTexture.class);
   Size chosen=null;double score=Double.MAX_VALUE;
   android.util.DisplayMetrics screen=getResources().getDisplayMetrics();
   int shortEdge=Math.min(screen.widthPixels,screen.heightPixels);
   int target=standardPreview?720:Math.max(1080,Math.min(1440,(int)(shortEdge*1.4)));
   for(Size s:sizes){
    int w=s.getWidth(),h=s.getHeight();
    if(w>(standardPreview?1280:1920)||h>(standardPreview?960:1440))continue;
    double cost=8*Math.abs((double)w/h-(double)photo.getWidth()/photo.getHeight())+
       Math.abs(Math.log((double)h/target));
    try{
     long ns=map.getOutputMinFrameDuration(SurfaceTexture.class,s);
     if(ns>42000000L)cost+=1.5;
    }catch(IllegalArgumentException ignored){}
    if(cost<score){score=cost;chosen=s;}
   }
   final Size size=chosen==null?sizes[0]:chosen;
   orientation=or(cc.get(SENSOR_ORIENTATION),90);
   texture.setDefaultBufferSize(size.getWidth(),size.getHeight());
   preview=new Surface(texture);
   reader=ImageReader.newInstance(photo.getWidth(),photo.getHeight(),raw?ImageFormat.RAW_SENSOR:ImageFormat.JPEG,2);
   int token=generation;
   reader.setOnImageAvailableListener(a->{
    if(a!=reader)return;
    Image im=a.acquireLatestImage();if(im==null)return;
    if(shot==null||frame!=null){im.close();return;}frame=im;process();
   },worker);
   camera.createCaptureSession(Arrays.asList(preview,reader.getSurface()),new CameraCaptureSession.StateCallback(){
    public void onConfigureFailed(CameraCaptureSession s){
     if(token!=generation)return;
     retryPreview();
    }
    public void onConfigured(CameraCaptureSession s){
     if(token!=generation){s.close();return;}
     try{
      session=s;live=camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);live.addTarget(preview);continuous(live);
      session.setRepeatingRequest(live.build(),null,worker);
      float max=raw||cc.get(CONTROL_ZOOM_RATIO_RANGE)==null?1:cc.get(CONTROL_ZOOM_RATIO_RANGE).getUpper();
      double aspect=(double)size.getWidth()/size.getHeight();
      android.util.Log.i("AxiomCam","Ready preview="+size+" photo="+photo);
      opening.success(Map.of("preview",size.toString(),"zoom",(double)max,"mp",Math.round(pixels(photo)/100000.)/10.,"ratio",orientation%180==0?aspect:1/aspect,"raw",raw));opening=null;
     }catch(Exception e){fail("Preview unavailable");}
    }
   },worker);
  }catch(Exception e){retryPreview();}
 }
 void setZoom(CaptureRequest.Builder b){if(!raw&&cc.get(CONTROL_ZOOM_RATIO_RANGE)!=null)b.set(CaptureRequest.CONTROL_ZOOM_RATIO,zoom);}
 void capture(MethodCall call,MethodChannel.Result r)throws Exception{
  if(session==null||shot!=null){error(r,"Reopen camera");return;}
  shot=r;settings=call;
  CaptureRequest.Builder b=camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
  b.addTarget(reader.getSurface());setZoom(b);continuous(b);
  if(live.get(CaptureRequest.CONTROL_AE_REGIONS)!=null)b.set(CaptureRequest.CONTROL_AE_REGIONS,live.get(CaptureRequest.CONTROL_AE_REGIONS));
  if(Objects.equals(live.get(CaptureRequest.CONTROL_AF_MODE),CaptureRequest.CONTROL_AF_MODE_AUTO)){
   b.set(CaptureRequest.CONTROL_AF_MODE,CaptureRequest.CONTROL_AF_MODE_AUTO);
   if(live.get(CaptureRequest.CONTROL_AF_REGIONS)!=null)b.set(CaptureRequest.CONTROL_AF_REGIONS,live.get(CaptureRequest.CONTROL_AF_REGIONS));
  }
  if(!raw){b.set(CaptureRequest.JPEG_QUALITY,(byte)100);b.set(CaptureRequest.JPEG_ORIENTATION,Boolean.TRUE.equals(call.argument("direct"))?orientation:0);}
  session.capture(b.build(),new CameraCaptureSession.CaptureCallback(){
   public void onCaptureCompleted(CameraCaptureSession s,CaptureRequest q,TotalCaptureResult res){if(shot==r){result=res;process();}}
   public void onCaptureFailed(CameraCaptureSession s,CaptureRequest q,CaptureFailure f){if(shot==r)finishShot("Capture failed");}
  },worker);
  worker.postDelayed(()->{if(shot==r)finishShot("Capture timed out");},15000);
 }
 void process(){
  if(result==null||frame==null)return;
  Long stamp=result.get(CaptureResult.SENSOR_TIMESTAMP);
  if(stamp!=null&&stamp!=frame.getTimestamp()){frame.close();frame=null;return;}
  Bitmap bitmap=null;
  String stage=raw?"RAW development":"JPEG decode";
  try{
   Image.Plane plane=frame.getPlanes()[0];ByteBuffer bytes=plane.getBuffer().slice();
   float[] m={0,0,0,0,1023,0,1,1,1,1,1,0,0,0,1,0,0,0,1};
   if(raw){
    if(plane.getPixelStride()!=2)throw new IOException();
    for(int i=0;i<4;i++)m[i]=cc.get(SENSOR_BLACK_LEVEL_PATTERN).getOffsetForIndex(i%2,i/2);
    float[] black=result.get(CaptureResult.SENSOR_DYNAMIC_BLACK_LEVEL);
    if(black!=null&&black.length==4)System.arraycopy(black,0,m,0,4);
    m[4]=or(result.get(CaptureResult.SENSOR_DYNAMIC_WHITE_LEVEL),cc.get(SENSOR_INFO_WHITE_LEVEL));m[5]=cc.get(SENSOR_INFO_COLOR_FILTER_ARRANGEMENT);
    RggbChannelVector g=result.get(CaptureResult.COLOR_CORRECTION_GAINS);
    ColorSpaceTransform t=result.get(CaptureResult.COLOR_CORRECTION_TRANSFORM);
    if(g==null||t==null)throw new IOException("Missing RAW calibration");
    g.copyTo(m,6);
    if(m[5]==2||m[5]==3){float tmp=m[7];m[7]=m[8];m[8]=tmp;}
    for(int i=0;i<9;i++)m[10+i]=t.getElement(i%3,i/3).floatValue();
    bitmap=Bitmap.createBitmap(frame.getWidth(),frame.getHeight(),Bitmap.Config.ARGB_8888);
   }else{
    byte[] jpeg=new byte[bytes.remaining()];bytes.get(jpeg);
    if(Boolean.TRUE.equals(settings.argument("direct"))){
     frame.close();frame=null;stage="Gallery";shot.success(save(null,jpeg));shot=null;return;
    }
    BitmapFactory.Options opts=new BitmapFactory.Options();opts.inMutable=true;opts.inPreferredConfig=Bitmap.Config.ARGB_8888;
    bitmap=BitmapFactory.decodeByteArray(jpeg,0,jpeg.length,opts);
   }
   if(bitmap==null||!render(bitmap,raw?bytes:null,raw?plane.getRowStride():0,m,settings.argument("curve")))throw new IOException();
   android.util.Log.i("AxiomCam",raw?"Engine RAW complete":"Engine JPEG complete");
   frame.close();frame=null;
   stage="Gallery";Map<String,Object> saved=save(bitmap,null);shot.success(saved);shot=null;
  }catch(Exception|OutOfMemoryError e){
   android.util.Log.e("AxiomCam",stage,e);
   if(raw && !stage.equals("Gallery")){
    if(frame!=null)frame.close();
    frame=null;result=null;
    MethodChannel.Result retry=shot;shot=null;
    retry.error("raw_failed","RAW unavailable. Switch to Natural.",null);
   }else finishShot(stage+" failed · "+e.getClass().getSimpleName()+(e instanceof IOException && e.getMessage()!=null?" · "+e.getMessage():""));
  }
  finally{if(bitmap!=null)bitmap.recycle();finishShot("Capture ended");}
 }
 Map<String,Object> save(Bitmap bitmap,byte[] direct)throws IOException{
  return save(bitmap,direct,orientation);
 }
 Map<String,Object> save(Bitmap bitmap,byte[] direct,int rotation)throws IOException{
  ContentResolver cr=getContentResolver();
  ContentValues v=new ContentValues();
  v.put(MediaStore.MediaColumns.DISPLAY_NAME,"AX_"+System.currentTimeMillis()+".jpg");
  v.put(MediaStore.MediaColumns.MIME_TYPE,"image/jpeg");
  v.put(MediaStore.MediaColumns.RELATIVE_PATH,Environment.DIRECTORY_PICTURES+"/Axiom");
  v.put(MediaStore.MediaColumns.IS_PENDING,1);
  Uri uri=cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,v);
  if(uri==null)throw new IOException("Cannot create image");
  boolean done=false;
  try{
   try(OutputStream out=cr.openOutputStream(uri,"w")){
    if(out==null)throw new IOException("Cannot open image");
    if(direct!=null)out.write(direct);
    else if(!bitmap.compress(Bitmap.CompressFormat.JPEG,98,out))throw new IOException("JPEG encoding failed");
   }
   if(direct==null)try(ParcelFileDescriptor fd=cr.openFileDescriptor(uri,"rw")){
    if(fd!=null){
     ExifInterface ex=new ExifInterface(fd.getFileDescriptor());
     ex.setAttribute(ExifInterface.TAG_ORIENTATION,String.valueOf(rotation==90?6:rotation==270?8:rotation==180?3:1));
     ex.saveAttributes();
    }
   }catch(IOException|RuntimeException e){android.util.Log.w("AxiomCam","Orientation tag unavailable",e);}
   long bytes;
   try(ParcelFileDescriptor fd=cr.openFileDescriptor(uri,"r")){
    bytes=fd==null?0:fd.getStatSize();
   }
   if(bytes<=0)throw new IOException("Empty JPEG");
   v.clear();v.put(MediaStore.MediaColumns.IS_PENDING,0);
   if(cr.update(uri,v,null,null)<1)throw new IOException("Could not publish to Gallery");
   done=true;
   android.util.Log.i("AxiomCam","Published JPEG bytes="+bytes);
   return Map.of("uri",uri.toString(),"bytes",bytes);
  }finally{
   if(!done)try{cr.delete(uri,null,null);}catch(RuntimeException ignored){}
  }
 }
 @Override protected void onDestroy(){if(worker!=null){worker.post(()->fail("Closed"));thread.quitSafely();}super.onDestroy();}
}
