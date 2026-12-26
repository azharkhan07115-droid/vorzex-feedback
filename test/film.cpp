#include "../native/engine.hpp"
#include <cassert>
int main(){
 int c[4096];for(int i=0;i<4096;i++)c[i]=std::lround(i*65535./4095);
 ax::Film f(c);uint8_t p[16*4]={};uint16_t src[20];float m[]={0,0,0,0,1023,0,1,1,1,1,1,0,0,0,1,0,0,0,1};
 for(int t=0;t<4;t++){
 m[5]=t;
 for(int i=0;i<20;i++)src[i]=512;
 f.render(p,16,4,4,src,5,m);
 for(int i=0;i<64;i++)assert(p[i]==(i%4==3?255:188));
 for(int y=0;y<4;y++)for(int x=0;x<4;x++)src[y*5+x]=((y%2)*2+x%2)==t?1023:0;
 f.render(p,16,4,4,src,5,m);
 assert(p[20]==255&&p[21]==0&&p[22]==0);
 }
 for(int i=0;i<256;i++){p[0]=p[1]=p[2]=i;f.render(p,4,1,1,nullptr,0,m);assert(std::abs(p[0]-i)<=1);}
}
