#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
namespace ax {
using std::clamp;
struct Film{
 const int* curve;
 uint8_t gamma[65536];
 float linear[256];
 Film(const int* c):curve(c){
  for(int i=0;i<65536;i++){
   float x=i/65535.f;
   gamma[i]=std::lround(255*(x<=.0031308f?12.92f*x:1.055f*std::pow(x,1/2.4f)-.055f));
  }
  for(int i=0;i<256;i++){
   float x=i/255.f;
   linear[i]=x<=.04045f?x/12.92f:std::pow((x+.055f)/1.055f,2.4f);
  }
 }
 void pixel(uint8_t* p,float r,float g,float b){
  float y=clamp(.2126f*r+.7152f*g+.0722f*b,0.f,1.f);
  float k=y*4095;int i=std::min(4094,int(k));
  float scale=(curve[i]+(k-i)*(curve[i+1]-curve[i]))/std::max(y,.000001f);
  auto encode=[&](float x){return gamma[int(clamp(x*scale+.5f,0.f,65535.f))];};
  p[0]=encode(r);p[1]=encode(g);p[2]=encode(b);p[3]=255;
 }
 void render(uint8_t* out,int stride,int w,int h,const uint16_t* raw,int pitch,const float* m){
  // m: black levels, white, CFA, RGGB gains, colour transform.
  int cfa=int(m[5]);
  auto sample=[&](int x,int y){
   x=clamp(x,0,w-1);y=clamp(y,0,h-1);
   int pos=(y%2)*2+x%2;
   float black=m[pos];
   return std::max(0.f,(raw[y*pitch+x]-black)/std::max(1.f,m[4]-black))*m[6+(pos^cfa)];
  };
  for(int y=0;y<h;y++)for(int x=0;x<w;x++){
   auto p=out+y*stride+4*x;
   if(!raw){pixel(p,linear[p[0]],linear[p[1]],linear[p[2]]);continue;}
   float center=sample(x,y),hor=(sample(x-1,y)+sample(x+1,y))*.5f;
   float ver=(sample(x,y-1)+sample(x,y+1))*.5f;
   float diag=(sample(x-1,y-1)+sample(x+1,y-1)+sample(x-1,y+1)+sample(x+1,y+1))*.25f;
   int t=((y%2)*2+x%2)^cfa;
   float r=t==0?center:t==1?hor:t==2?ver:diag;
   float g=t==1||t==2?center:(hor+ver)*.5f;
   float b=t==3?center:t==1?ver:t==2?hor:diag;
   auto row=[&](int n){return r*m[n]+g*m[n+1]+b*m[n+2];};
   pixel(p,row(10),row(13),row(16));
  }
 }
};
}
