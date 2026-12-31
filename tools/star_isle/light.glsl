#version 430
uniform usampler3D scene, cells;
uniform sampler3D lamps;
uniform sampler2DArray atlas;
uniform sampler2D meta;
uniform vec3 eye,target;
uniform vec2 resolution;
uniform float fov;
uniform int sampleID,wide;
out vec4 pixel;
const vec3 extent=vec3(544,384,448), offset=vec3(272,64,224);
float hash(vec2 p){vec3 q=fract(p.xyx*vec3(.1031,.103,.0973));q+=dot(q,q.yzx+33.33);return fract((q.x+q.y)*q.z);}
float cloudNoise(vec2 p){vec2 i=floor(p),f=fract(p);f=f*f*(3.-2.*f);return mix(mix(hash(i),hash(i+vec2(1,0)),f.x),mix(hash(i+vec2(0,1)),hash(i+1.),f.x),f.y);}
float nebula(vec2 p){float c=0.,w=.53;for(int i=0;i<7;i++){c+=w*cloudNoise(p);p=mat2(1.73,.97,-.97,1.73)*p+.4;w*=.51;}return c;}
vec3 sky(vec2 uv,vec3 dir){
 if(wide==0)return mix(vec3(.88,.87,.92),vec3(.28,.59,.88),smoothstep(-.08,.68,dir.y));
 vec2 p=uv*vec2(3.5,2.);float f=nebula(p+nebula(p*1.6));
 float glow=exp(-abs(uv.y*.98-.06-.19*sin(uv.x*4.)+.49*(f-.5))*4.2);
 vec3 c=vec3(.058,.052,.16)+vec3(.25,.15,.39)*f+glow*vec3(.68,.46,.77)*f;
 float wisps=nebula(p*3.1+nebula(p*4.3));
 c+=vec3(.99,.72,.98)*exp(-abs(uv.y-.18*sin(uv.x*6.)+.34*(wisps-.55))*9.)*max(0.,wisps-.24);
 c+=vec3(.31,.3,.32)*pow(f,4.)+vec3(.24,.32,.47)*exp(-length(uv-vec2(.06,.1))*4.);
 for(float i=0.;i<3.;i++){vec2 t=uv*(395.-i*148.);vec2 q=floor(t);float r=hash(q);if(r>.83){float d=length(fract(t)-vec2(hash(q+4.),hash(q+9.)));c+=pow(r,23.)*exp(-d*18.)*(1.1+.39*i);}}
 return c;
}
float mn(vec3 x){return min(x.x,min(x.y,x.z));} float mx(vec3 x){return max(x.x,max(x.y,x.z));}
vec3 normalAt(vec3 near,vec3 d){return -sign(d)*step(near.yzx,near)*step(near.zxy,near);}
bool box(vec3 ro,vec3 inv,vec3 lo,vec3 hi,inout float t,inout vec3 norm){
 vec3 a=(lo-ro)*inv,b=(hi-ro)*inv,l=min(a,b);float s=mx(l);
 if(mn(max(a,b))<=max(s,0.)||s>t)return false;
 t=s;norm=normalAt(l,inv);return true;
}
bool part(int k,vec3 p,vec3 inv,inout float t,inout vec3 n){
 vec3 lo=vec3(0),hi=vec3(1);bool hit=false;t=1e5;
 if(k==1)hi.y=.5;if(k==2)lo.y=.5;
 if(k>=3&&k<=10){
    bool up=k>=7; hit=box(p,inv,vec3(0,up?.5:0.,0),vec3(1,up?1.:.5,1),t,n);
    int facing=(k-3)%4;if(facing==0)hi.z=.5;if(facing==1)lo.x=.5;if(facing==2)lo.z=.5;if(facing==3)hi.x=.5;
 }
 if(k==11)hi.y=.0625;
 if(k>=12&&k<=16){float w=k==12?.125:k==13?.25:k==14?.09:.2;lo.xz=vec2(.5-w);hi.xz=vec2(.5+w);if(k==15)hi.y=.55;if(k==16)lo.y=.33;}
 if(k==17){for(int i=-1;i<=1;i+=2){float s=(.5-p.x+float(i)*(.5-p.z))/(1./inv.x+float(i)/inv.z);vec3 v=p+s/inv;if(mn(v)>=0.&&mx(v)<=1.&&s<t){t=s;n=vec3(0,0,1);hit=true;}}return hit;}
 return box(p,inv,lo,hi,t,n)||hit;
}
struct Surface{vec3 albedo;vec3 normal;float distance;float glow;int kind;};
bool trace(vec3 orig,vec3 dir,float farT,bool shadow,out Surface obj){
 vec3 inv=1./dir;vec3 l=-orig*inv,h=(extent-orig)*inv;
 float t=max(.001,mx(min(l,h)));float end=min(farT,mn(max(l,h)));
 vec3 sense=step(vec3(0),dir);
 for(int j=0;j<830 && t<end;j++){
    vec3 p=orig+dir*t+sign(dir)*.00017;vec3 c=floor(p);
    if(texelFetch(cells,ivec3(c.xzy)>>3,0).r==0u){t=mn(((floor(c*.125)+sense)*8.-orig)*inv);continue;}
    int id=int(texelFetch(scene,ivec3(c.xzy),0).r);
    float exitT=mn((c+sense-orig)*inv);
    if(id!=0){
      vec2 info=texelFetch(meta,ivec2(id,0),0).xy;int k=int(info.x);
      vec3 norm=normalAt((c+1.-sense-orig)*inv,dir);float s=t;
      if(k>=1&&k<=17){if(!part(k,orig-c,inv,s,norm)){t=exitT;continue;}}
      vec3 f=clamp(orig+dir*s-c,0.,.999999);
      vec2 uv=abs(norm.y)>.1?f.xz:vec2(abs(norm.x)>.1?f.z:f.x,1.-f.y);
      if(k==21&&abs(norm.y)<.5)uv=uv.yx;if(k==22&&abs(norm.y)<.5)uv=uv.yx;
      int face=k==21?int(abs(norm.x)):k==22?int(abs(norm.z)):norm.y>.1?1:norm.y<-.1?2:0;
      vec4 tex=textureLod(atlas,vec3(uv,float(id*3+face)),0.);
      if(k==18){tex.rgb=vec3(.18,.42,.69)+.21*tex.rgb;tex.a=1.;}
      if(k==19)tex.a=.54;
      if(tex.a>.32){obj=Surface(tex.rgb,norm,s,info.y,k);return true;}
    }
    t=exitT;
 }return false;
}
uniform sampler2DArray skins;
uniform vec4 actors[7];
void bodyPart(int id,vec3 p,vec3 inv,vec3 lo,vec3 size,vec2 origin,inout Surface m){
 float t=m.distance*17.06667; vec3 n;
 if(!box(p,inv,lo,lo+size,t,n))return;
 vec3 f=clamp(p+t/inv-lo,vec3(0),size-.001);vec2 uv=vec2(0,size.z+size.y-f.y);
 if(n.z<-.5)uv.x=size.z+f.x;
 else if(n.z>.5)uv.x=2.*(size.z+size.x)-f.x;
 else if(n.x<-.5)uv.x=size.z-f.z;
 else if(n.x>.5)uv.x=size.z+size.x+f.z;
 else uv=vec2(size.z+f.x+step(n.y,0.)*size.x,f.z);
 vec4 c=texelFetch(skins,ivec3(origin+uv,id),0);if(c.a<.3)return;
 m=Surface(c.rgb,n,t/17.06667,0.,0);
}
void residents(vec3 o,vec3 d,inout Surface m){
 for(int id=0;id<7;id++){
   vec3 q=o-offset-actors[id].xyz;vec3 diff=q+vec3(0,-1.,0);
   if(length(cross(diff,d))>1.3||dot(diff,d)>0.)continue;
   vec3 p=q*17.06667;vec3 inv=1./d;
   bodyPart(id,p,inv,vec3(-4,24,-4),vec3(8,10,8),vec2(0,0),m);
   bodyPart(id,p,inv,vec3(-1,23,-6),vec3(2,4,2),vec2(24,0),m);
   bodyPart(id,p,inv,vec3(-4,12,-3),vec3(8,12,6),vec2(16,20),m);
   bodyPart(id,p,inv,vec3(-4.22,6,-3.22),vec3(8.44,18.3,6.44),vec2(0,38),m);
   for(int i=0;i<2;i++){
     bodyPart(id,p,inv,vec3(-4+i*4,0,-2),vec3(4,12,4),vec2(0,22),m);
     bodyPart(id,p,inv,vec3(-8+i*12,15,-3),vec3(4,8,4),vec2(44,22),m);
   }
   bodyPart(id,p,inv,vec3(-6,15,-7),vec3(12,4,4),vec2(40,38),m);
 }
}
void main(){
 vec2 seed=gl_FragCoord.xy+vec2(sampleID*113,sampleID*45);
 vec2 jitter=sampleID==0?vec2(0):vec2(hash(seed),hash(seed+23.))-.5;
 vec2 uv=(gl_FragCoord.xy+jitter)/resolution-.5;
 vec3 z=normalize(target-eye),x=normalize(cross(z,vec3(0,1,0))),y=cross(x,z);
 vec3 d=normalize(z+fov*(x*uv.x+y*uv.y*resolution.y/resolution.x));
 vec3 o=eye+offset;Surface m,b;vec3 bg=sky(uv,d);
 if(!trace(o,d,1600.,false,m)){pixel=vec4(bg,1);return;}
 if(wide==0)residents(o,d,m);
 vec3 n=m.normal,p=o+m.distance*d+n*.004;
 vec3 random=vec3(hash(seed+12.),hash(seed+41.),hash(seed+54.))*2.-1.;
 vec3 sun=normalize(vec3(.64,.85,.48)+.046*random);
 float nd=max(dot(n,sun),0.);float lit=nd;
 if(nd>0.&&trace(p,sun,360.,true,b))lit=0.;
 vec3 bounce=normalize(n+normalize(random)*.96);
 float occ=trace(p,bounce,12.,true,b)?exp(-.27*b.distance):0.;
 float lamp=textureLod(lamps,p.xzy/extent.xzy,0.).x;
 vec3 indirect=vec3(.77,.83,.98)*(.83+.19*n.y-.08*n.x)*(1.-.55*occ);
 vec3 direct=vec3(.91,.80,.56)*lit;
 vec3 surface=m.albedo*(indirect+direct+lamp*vec3(.49,.31,.13));
 if(p.y<133.) surface*=mix(vec3(.46,.51,.65),vec3(.94,.93,1.),smoothstep(46.,158.,p.y));
 if(m.glow>.01)surface=mix(surface,m.albedo*1.12+vec3(.14,.075,.02),min(1.,m.glow));
 if(m.kind==18)surface=mix(surface,vec3(.42,.73,.97),.27+.32*abs(n.y-1.)*cloudNoise(vec2(p.x*3.+p.z,p.y*.05)));
 if(m.kind==19)surface=mix(surface,vec3(.27,.36,.45),.41);
 float fog=wide==1?clamp((m.distance-length(target-eye)+165.)*.00074,0.,.36):1.-exp(-m.distance*.00155);
 vec3 col=mix(surface,wide==1?vec3(.52,.46,.79):vec3(.68,.78,.88),fog);
 col=(col-.35)*1.13+.35;col*=1.-.26*dot(uv,uv);pixel=vec4(col,1);
}
