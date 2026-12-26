#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>
namespace ax {
using std::clamp;
struct RGB {
 float r,g,b;
 float y() const {return .2126f*r+.7152f*g+.0722f*b;}
 RGB operator+(RGB a)const{return {r+a.r,g+a.g,b+a.b};}
 RGB operator-(RGB a)const{return {r-a.r,g-a.g,b-a.b};}
 RGB operator*(float k)const{return {r*k,g*k,b*k};}
};
inline RGB gray(float y){return {y,y,y};}
struct Film{
 const int* curve;
 uint8_t gamma[65536];
 float linear[256];
 explicit Film(const int* c):curve(c){
  for(int i=0;i<65536;i++){
   float x=i/65535.f;
   gamma[i]=std::lround(255*(x<=.0031308f?12.92f*x:1.055f*std::pow(x,1/2.4f)-.055f));
  }
  for(int i=0;i<256;i++){
   float x=i/255.f;
   linear[i]=x<=.04045f?x/12.92f:std::pow((x+.055f)/1.055f,2.4f);
  }
 }
 float tone(float y)const{
  float k=clamp(y,0.f,1.f)*4095;int i=std::min(4094,int(k));
  return (curve[i]+(k-i)*(curve[i+1]-curve[i]))/65535.f;
 }
 void write(uint8_t* p,RGB a,float y,float gain)const{
  // Reduce chroma toward the neutral axis before an individual channel clips.
  RGB d=(a-gray(a.y()))*gain;
  float hi=std::max({d.r,d.g,d.b}),lo=std::min({d.r,d.g,d.b});
  float k=1;
  if(hi>1-y)k=(1-y)/hi;
  if(lo< -y)k=std::min(k,-y/lo);
  auto encode=[&](float v){return gamma[int(clamp(y+v*k,0.f,1.f)*65535+.5f)];};
  p[0]=encode(d.r);p[1]=encode(d.g);p[2]=encode(d.b);p[3]=255;
 }
 void render(uint8_t* out,int stride,int w,int h,const uint16_t* raw,int pitch,const float* m){
  // Preserve CFA parity at borders. m[0..3] are sensor-position black levels.
  int cfa=raw?int(m[5]):0;
  float scale[4]={};
  if(raw&&(w<2||h<2||cfa<0||cfa>3))return;
  if(raw)for(int i=0;i<4;i++)scale[i]=m[6+(i^cfa)]/std::max(1.f,m[4]-m[i]);
  auto sample=[&](int x,int y){
   x=x<0?1:x>=w?w-2:x;y=y<0?1:y>=h?h-2:y;
   int pos=(y%2)*2+x%2;
   return std::max(0.f,raw[y*pitch+x]-m[pos])*scale[pos];
  };
  auto read=[&](int x,int y)->RGB{
   if(!raw){
    auto p=out+y*stride+4*x;
    return {linear[p[0]],linear[p[1]],linear[p[2]]};
   }
   int t=((y%2)*2+x%2)^cfa;
   float a=sample(x,y),l=sample(x-1,y),r=sample(x+1,y),u=sample(x,y-1),d=sample(x,y+1);
   float H=(l+r)*.5f,V=(u+d)*.5f;
   RGB v;
   if(t==1||t==2)v=t==1?RGB{H,a,V}:RGB{V,a,H};
   else{
    // Interpolate along the smoother axis and diagonal.
    float dh=std::abs(l-r)+.003f,dv=std::abs(u-d)+.003f;
    float green=(H*dv+V*dh)/(dh+dv);
    float nw=sample(x-1,y-1),ne=sample(x+1,y-1),sw=sample(x-1,y+1),se=sample(x+1,y+1);
    float da=std::abs(nw-se)+.003f,db=std::abs(ne-sw)+.003f;
    float other=.5f*((nw+se)*db+(ne+sw)*da)/(da+db);
    v=t==0?RGB{a,green,other}:RGB{other,green,a};
   }
   auto row=[&](int i){return v.r*m[i]+v.g*m[i+1]+v.b*m[i+2];};
   return {row(10),row(13),row(16)};
  };
  // Robust, sparse scene statistics before any in-place writes.
  int hist[512]={},noise[128]={},n=0;
  int dx=std::max(1,w/160)|1,dy=std::max(1,h/120)|1;
  for(int y=0;y<h;y+=dy)for(int x=0;x<w;x+=dx){
   float a=read(x,y).y(),b=read(std::min(w-1,x+1),y).y();
   float c=read(x,std::min(h-1,y+1)).y();
   hist[int(clamp(a,0.f,1.f)*511)]++;
   noise[int(std::min(127.f,4096*std::min(std::abs(a-b),std::abs(a-c))))]++;
   n++;
  }
  auto percentile=[&](int* bins,int len,float q){
   int rank=int((n-1)*q),i=0;
   while(i<len-1&&rank>=bins[i])rank-=bins[i++];
   return i;
  };
  float med=percentile(hist,512,.5f)/511.f;
  float bright=percentile(hist,512,.985f)/511.f;
  float dark=percentile(hist,512,.02f)/511.f;
  float sigma=clamp(percentile(noise,128,.5f)/2300.f,.001f,.019f);
  float strength=clamp((bright-dark)*5,0.f,1.f);
  float lift=clamp((.17f-med)*2,-.10f,.32f)*strength;
  float shoulder=clamp((bright-.72f)*.42f,0.f,.11f)*strength;
  // Three scanlines keep the original neighbours available during in-place RGB rendering.
  std::vector<RGB> rows(3*w);
  auto fill=[&](int y){for(int x=0;x<w;x++)rows[(y%3)*w+x]=read(x,y);};
  fill(0);
  for(int y=0;y<h;y++){
   if(y+1<h)fill(y+1);
   for(int x=0;x<w;x++){
    RGB center=rows[(y%3)*w+x],sum=center*2;
    float l=center.y(),weight=2;
    float range=.006f+sigma*2.6f+.022f*clamp(l,0.f,1.f);
    for(int j=std::max(0,y-1);j<=std::min(y+1,h-1);j++){
     auto row=&rows[(j%3)*w];
     for(int i=std::max(0,x-1);i<=std::min(x+1,w-1);i++){
      if(i==x&&j==y)continue;
      RGB z=row[i];float diff=(z.y()-l)/range;
      float k=(i==x||j==y?1.f:.67f)/(1+diff*diff);
      sum=sum+z*k;weight+=k;
     }
    }
    RGB base=sum*(1/weight);
    float detail=l-base.y(),mag=std::abs(detail);
    float gate=clamp((mag-sigma)/(sigma*2+.001f),0.f,1.f);
    float adjust=detail*(.34f*gate-(1-gate)*.62f);
    float denoise=clamp(.22f+sigma*16+.15f*(1-l)-.19f*gate,0.f,.68f);
    RGB color=center+(base-center)*denoise;
    float v=std::max(0.f,l+clamp(adjust,-.016f,.016f));
    float t=clamp(v,0.f,1.f);
    float mapped=v*(1+lift*(1-t)*(1-t));
    if(mapped>.72f&&shoulder>0){
     float excess=mapped-.72f;
     mapped=.72f+excess/(1+shoulder*excess*5);
    }
    float target=tone(mapped);
    write(out+y*stride+4*x,color,target,target/std::max(.0001f,v));
   }
  }
 }
};
}
