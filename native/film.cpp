#include "engine.hpp"
#include <jni.h>
#include <android/bitmap.h>
extern "C" JNIEXPORT jboolean JNICALL Java_com_axiom_camera_MainActivity_render(
 JNIEnv* e,jclass,jobject bitmap,jobject buffer,jint pitch,jfloatArray meta,jintArray lut){
 AndroidBitmapInfo info{};
 if(AndroidBitmap_getInfo(e,bitmap,&info)||info.format!=ANDROID_BITMAP_FORMAT_RGBA_8888||
    e->GetArrayLength(meta)!=19||e->GetArrayLength(lut)!=4096)return false;
 auto src=buffer?static_cast<const uint16_t*>(e->GetDirectBufferAddress(buffer)):nullptr;
 if(buffer&&(!src||pitch%2||pitch<2*int(info.width)||e->GetDirectBufferCapacity(buffer)<(info.height-1LL)*pitch+2*info.width))return false;
 float m[19];int c[4096];e->GetFloatArrayRegion(meta,0,19,m);e->GetIntArrayRegion(lut,0,4096,c);
 ax::Film film(c);void* dst=nullptr;
 if(AndroidBitmap_lockPixels(e,bitmap,&dst))return false;
 film.render(static_cast<uint8_t*>(dst),info.stride,info.width,info.height,src,pitch/2,m);
 AndroidBitmap_unlockPixels(e,bitmap);return true;
}
