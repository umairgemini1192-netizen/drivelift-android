package com.drivelift.app.ui

/*
 * The light inside the living glass (owner's go, 31 December 2026: "Perfect"), in AGSL. Every
 * face draws one glass ball: `p` runs from -1 to 1 inside it, y up. The figures are the ones of
 * the approved sample. LivingParts.kt says when each one is drawn and what stands in for it
 * where shaders do not run.
 */

internal const val LIVE_NOISE = """
float fall(float x) {
    return exp(clamp(x,-60.0,60.0));
}
float power(float x,float y) {
    return exp2(max(log2(max(x,0.000001))*y,-80.0));
}
float sq(float x) {
    return x*x;
}
float h21(float2 p) {
    p=fract(p*float2(123.34,345.45));
    p+=dot(p,p+34.345);
    return fract(p.x*p.y);
}
float vn(float2 p) {
    float2 i=floor(p),f=fract(p);
    f=f*f*(3.0-2.0*f);
    return mix(mix(h21(i),h21(i+float2(1,0)),f.x),mix(h21(i+float2(0,1)),h21(i+float2(1,1)),f.x),f.y);
}
float fb3(float2 p) {
    float a=0.55,s=0.0;
    for(int i=0;i<3;i++) {
        s+=a*vn(p);
        p=float2(1.6*p.x+1.2*p.y,-1.2*p.x+1.6*p.y)+7.1;
        a*=0.5;
    }
    return s;
}
"""

private const val LIVE_BALL = LIVE_NOISE + """
uniform float2 ctr;
uniform float R;
uniform float time;
float3 lens(float3 c,float2 p,float3 rimc) {
    float r=length(p);
    c*=1.0-0.72*smoothstep(0.72,1.0,r);
    float cr=smoothstep(0.90,0.965,r)*(1.0-smoothstep(0.965,0.995,r));
    float an=dot(normalize(p+0.0001),normalize(float2(-0.55,0.83)));
    return c+rimc*cr*(0.46*power(max(an,0.0),3.0)+0.18*power(max(-an,0.0),5.0));
}
float calm(float2 p,float2 s) {
    return fall(-power(sq(p.x/s.x)+sq(p.y/s.y),2.0));
}
"""

/** Bluetooth: two lights circle each other; with something connected they hold on to each other. */
internal const val LIVE_ORBITS = LIVE_BALL + """
uniform float on;
uniform float lk;
uniform float3 col;
float2 orb(float a,float s) {
    float2 q=float2(cos(a),sin(a)*0.42)*0.74;
    float k=s<0.5?0.62:-0.62;
    return float2(q.x*cos(k)-q.y*sin(k),q.x*sin(k)+q.y*cos(k));
}
half4 main(float2 xy) {
    float2 p=(xy-ctr)/R;
    p.y=-p.y;
    float r=length(p);
    if(r>1.004) return half4(0.0);
    float n=fb3(p*2.2+float2(time*0.10,-time*0.07));
    float3 c=float3(0.006,0.014,0.022)+col*(0.07+0.62*n*n*n)*mix(0.25,1.0,on)*(1.25-r);
    for(int s=0;s<2;s++) {
        float fs=float(s);
        float a=time*1.5+fs*3.14159;
        for(int i=0;i<16;i++) {
            float fi=float(i);
            float2 q=p-orb(a-fi*0.095,fs);
            float f=1.0-fi/16.0;
            c+=mix(col,float3(1.0),0.55*f*f*f)*fall(-dot(q,q)/(0.0016+0.0028*f))*f*f*(i==0?1.6:0.42)*on;
        }
    }
    float2 A=orb(time*1.5,0.0),B=orb(time*1.5+3.14159,1.0),d=B-A;
    float u=clamp(dot(p-A,d)/dot(d,d),0.0,1.0);
    float l=length(p-A-d*u);
    c+=col*fall(-sq(l/0.022))*lk*(0.35+0.5*fall(-sq((fract(time*0.9)-u)/0.10)));
    c*=1.0-0.45*calm(p,float2(0.42,0.50));
    c=lens(c,p,mix(col,float3(0.7,0.95,1.0),0.6));
    float a=smoothstep(1.002,0.996,r);
    return half4(half3(clamp(c,0.0,1.0)*a),half(a));
}
"""

/** Sound: rings leave the bell, a tense string, or still water under a moon. */
internal const val LIVE_SOUND = LIVE_BALL + """
uniform float3 w;
uniform float3 cr;
uniform float3 cv;
uniform float3 cs;
uniform float hit;
half4 main(float2 xy) {
    float2 p=(xy-ctr)/R;
    p.y=-p.y;
    float r=length(p);
    if(r>1.004) return half4(0.0);
    float3 c=float3(0.006,0.014,0.022);
    float3 k=cr*w.x+cv*w.y+cs*w.z;
    c+=k*0.07*(1.2-r);
    float an=atan(p.y,p.x);
    for(int i=0;i<3;i++) {
        float u=fract(time*0.42+float(i)/3.0);
        float q=abs(r-(0.26+u*0.80)+0.012*sin(an*7.0+time*5.0));
        c+=cr*w.x*fall(-sq(q/(0.018+0.03*u)))*(1.0-u)*(1.0-u)*0.95;
    }
    for(int i=0;i<3;i++) {
        float fi=float(i);
        float y=(0.30-0.09*fi)*sin(p.x*(9.0+3.0*fi)+fi)*sin(time*(23.0+5.0*fi))*(1.0-p.x*p.x);
        float d=abs(p.y-y);
        c+=cv*w.y*(fall(-sq(d/0.016))*0.75+fall(-d/0.07)*0.18)*(1.0-0.28*fi);
    }
    float h=p.y+0.34;
    float sk=smoothstep(0.0,0.02,h);
    float st=step(0.985,h21(floor(p*26.0)))*sk*0.5;
    float moon=smoothstep(0.17,0.155,length(p-float2(0.36,0.44)))*smoothstep(0.12,0.17,length(p-float2(0.43,0.49)));
    float wa=(1.0-sk)*fall(-sq((p.x-0.36+0.03*sin(p.y*60.0+time*0.6))/0.07))*0.55;
    c+=w.z*(cs*(sk*0.20*(1.0-h)+(1.0-sk)*0.07+fall(-abs(h)*40.0)*0.55)+float3(0.85,0.88,1.0)*(moon*0.85+wa*0.5+st));
    c+=k*hit*fall(-sq((r-1.05*(1.0-hit))/0.10))*0.9;
    c*=1.0-0.52*calm(p,float2(0.42,0.46));
    c=lens(c,p,mix(k,float3(0.7,0.95,1.0),0.6));
    float a=smoothstep(1.002,0.996,r);
    return half4(half3(clamp(c,0.0,1.0)*a),half(a));
}
"""

/** Torch: a lamp behind the glass, as bright as its level. */
internal const val LIVE_LAMP = LIVE_BALL + """
uniform float on;
uniform float lvl;
uniform float3 col;
half4 main(float2 xy) {
    float2 p=(xy-ctr)/R;
    p.y=-p.y;
    float r=length(p);
    if(r>1.004) return half4(0.0);
    float3 c=float3(0.008,0.014,0.020)+float3(0.10,0.13,0.15)*(0.35*fall(-sq((r-0.62)/0.05))+0.22*fall(-sq((r-0.84)/0.03)))*(1.0-on);
    float an=atan(p.x,p.y);
    float ray=power(vn(float2(an*5.0+3.0,time*0.35)),2.0)*0.8+power(vn(float2(an*13.0,time*0.6)),3.0)*0.7;
    float g=on*(0.35+0.65*lvl);
    c+=col*g*(0.95*fall(-r*1.5)+0.55*ray*fall(-r*0.9)+0.25);
    c+=float3(1.0,0.93,0.78)*g*fall(-r*r*5.0)*1.15;
    c+=col*g*0.5*fall(-sq((r-0.72)/0.012));
    c=c/(1.0+0.25*max(max(c.r,c.g),c.b));
    c*=1.0-0.40*calm(p,float2(0.40,0.46))*(1.0-0.2*on);
    c=lens(c,p,mix(float3(0.7,0.95,1.0),col,on));
    float a=smoothstep(1.002,0.996,r);
    return half4(half3(clamp(c,0.0,1.0)*a),half(a));
}
"""

/** Android Auto: the road runs while it is on and stops when it is off. */
internal const val LIVE_ROAD = LIVE_BALL + """
uniform float on;
uniform float run;
uniform float busy;
uniform float3 col;
half4 main(float2 xy) {
    float2 p=(xy-ctr)/R;
    p.y=-p.y;
    float r=length(p);
    if(r>1.004) return half4(0.0);
    float hz=0.10;
    float h=hz-p.y;
    float g=mix(0.16,1.0,on);
    float3 c=float3(0.006,0.014,0.022);
    if(h>0.0) {
        float z=0.34/(h+0.02);
        float x=p.x*z*1.9;
        float f=fall(-z*0.16);
        c+=float3(0.02,0.035,0.045)*f;
        float px=0.030*z;
        float e=fall(-sq((abs(x)-1.15)/max(px,0.05)));
        float lane=fall(-sq(x/max(px*0.8,0.035)))*smoothstep(0.42,0.5,fract(z*0.9+run))*smoothstep(1.0,0.92,fract(z*0.9+run));
        float side=power(vn(float2(floor(abs(x)*1.4)*7.0,z*2.2+run*2.4)),7.0)*smoothstep(1.4,2.2,abs(x));
        c+=(col*e*0.95+float3(0.9,0.97,1.0)*lane*0.9+col*side*1.1)*f*g;
    }  else {
        float s=power(vn(float2(atan(p.x,p.y-hz)*16.0,length(p-float2(0.0,hz))*3.0-run*1.1)),9.0);
        c+=mix(col,float3(1.0),0.4)*s*1.2*g*smoothstep(0.0,0.4,-h);
    }
    c+=col*fall(-abs(h)*17.0)*fall(-sq(p.x/0.62))*0.75*g;
    float an=atan(p.x,p.y)/6.2831853+0.5;
    float d=fract(an-time*0.9);
    c+=mix(col,float3(1.0),0.4)*busy*fall(-sq((r-0.80)/0.016))*power(d,3.0);
    c*=1.0-0.45*calm(p-float2(0.0,0.03),float2(0.50,0.40));
    c=lens(c,p,float3(0.6,0.93,1.0));
    float a=smoothstep(1.002,0.996,r);
    return half4(half3(clamp(c,0.0,1.0)*a),half(a));
}
"""

/** A network: a globe with traffic on its parallels, download one way and upload the other. */
internal const val LIVE_GLOBE = LIVE_BALL + """
uniform float dn;
uniform float up;
uniform float3 col;
uniform float3 col2;
uniform float g;
uniform float3 air;
float ln(float x,float w) {
    float f=abs(fract(x+0.5)-0.5);
    return fall(-sq(f/w));
}
half4 main(float2 xy) {
    float2 p=(xy-ctr)/R;
    p.y=-p.y;
    float r=length(p);
    if(r>1.004) return half4(0.0);
    float z=sqrt(max(0.0,1.0-r*r));
    float t=time*0.13;
    float ct=0.93,st=0.36;
    float3 v=float3(p.x,p.y*ct+z*st,-p.y*st+z*ct);
    float lat=asin(clamp(v.y,-1.0,1.0));
    float lon=atan(v.x,v.z)+t;
    float px=0.9/max(z,0.16);
    float a1=ln(lon*12.0/6.2831853,0.013*px),a2=ln(lat*10.0/3.14159,0.013*px);
    float grid=0.55*a1+0.55*a2;
    float2 id=float2(floor(lon*12.0/6.2831853+0.5),floor(lat*10.0/3.14159+0.5));
    float tw=0.5+0.5*sin(time*(1.0+2.0*h21(id))+h21(id+3.0)*6.3);
    float dot_=ln(lon*12.0/6.2831853,0.045*px)*ln(lat*10.0/3.14159,0.045*px)*tw;
    float n=fb3(float2(lon*1.6+t*2.0,lat*2.4-time*0.05));
    float n2=fb3(float2(lon*3.1-t*3.0,lat*4.0)+n*2.2);
    float au=smoothstep(0.34,0.78,n2)*(0.35+0.65*z);
    float3 c=float3(0.004,0.014,0.024)+air*(0.10*z+0.34*au*g+0.05)+air*fall(-(1.0-r)*7.0)*0.42*g;
    c+=mix(air,float3(1.0),0.15)*grid*0.44*(0.30+0.70*z)*mix(0.5,1.0,g)+mix(air,float3(1.0),0.6)*dot_*0.75*g*(0.3+0.7*z);
    for(int i=0;i<9;i++) {
        float fi=float(i)-4.0;
        float la=fi*0.31416;
        float s=mod(float(i),2.0);
        float sp=s<0.5?dn:-up;
        float d=abs(lat-la);
        float u=fract(lon*(1.0/6.2831853)*3.0-sp+h21(float2(fi,2.0))*3.0);
        u=sp>=0.0?u:1.0-u;
        float tr=power(u,6.0)*smoothstep(1.0,0.985,u);
        float3 k=s<0.5?col:col2;
        c+=mix(k,float3(1.0),0.55*power(u,30.0))*tr*(fall(-sq(d/0.022))*2.1+fall(-d/0.07)*0.30)*(0.25+0.75*z)*g;
    }
    c*=1.0-0.60*calm(p,float2(0.62,0.56));
    c=c/(1.0+0.18*max(max(c.r,c.g),c.b));
    c=lens(c,p,float3(0.55,0.90,1.0));
    float a=smoothstep(1.002,0.996,r);
    return half4(half3(clamp(c,0.0,1.0)*a),half(a));
}
"""

/** A level: liquid up to it, with waves on its skin. */
internal const val LIVE_LIQUID = LIVE_BALL + """
uniform float lvl;
uniform float run;
uniform float dir;
uniform float spd;
uniform float3 col;
uniform float slosh;
uniform float amp;
uniform float flash;
uniform float on;
uniform float2 txt;
uniform float ty;
float wave(float x,float o) {
    return slosh*x*0.34+amp*(0.030*sin(x*4.3+time*2.3+o)+0.017*sin(x*8.7-time*3.4+o*2.0)+0.010*sin(x*15.0+time*4.9+o));
}
half4 main(float2 xy) {
    float2 p=(xy-ctr)/R;
    p.y=-p.y;
    float r=length(p);
    if(r>1.004) return half4(0.0);
    float2 q=p*(1.0+0.09*power(r,4.0));
    float top=mix(-1.12,1.10,lvl);
    float back=top+0.045+wave(q.x,2.6);
    float d=top+wave(q.x,0.0)-q.y;
    float tm=calm(p-float2(0.0,ty),txt);
    float3 deep=col*float3(0.10,0.12,0.17)+float3(0.0,0.006,0.012);
    float3 c=float3(0.006,0.016,0.024)+col*0.045*(1.0+q.y)+col*0.05*fall(-abs(q.y-top)*3.0);
    float b=smoothstep(-0.004,0.004,back-q.y);
    c=mix(c,deep*1.5+col*0.12*fall(-(back-q.y)*5.0),b);
    c+=col*0.34*fall(-sq((back-q.y)/0.007));
    float in_=smoothstep(-0.004,0.004,d);
    float n=fb3(q*float2(2.6,1.7)+float2(time*0.10,-dir*run*0.16));
    float n2=fb3(q*float2(5.5,3.0)+n*2.0+float2(-time*0.16,-dir*run*0.30));
    float caust=power(clamp(1.0-abs(n2-0.5)*2.6,0.0,1.0),6.0);
    float3 body=mix(col*0.42,deep,smoothstep(0.0,1.15,d))*(0.62+0.62*n)+col*caust*0.22;
    c=mix(c,body,in_*0.96);
    c+=mix(col,float3(1.0),0.55)*fall(-sq(d/0.0075))*0.95+col*0.42*fall(-abs(d)/0.045)+col*0.10*fall(-abs(d)/0.17);
    float cl=sqrt(max(1.0-q.y*q.y,0.0009));
    float sn=q.x/cl;
    if(abs(sn)<1.0) {
        float lon=asin(clamp(sn,-1.0,1.0));
        float lat=asin(clamp(q.y,-1.0,1.0));
        float L=0.0;
        float W=0.0;
        for(int i=0;i<3;i++) {
            float fi=float(i);
            float N=9.0+5.0*fi;
            float u=(lon/3.14159+0.5+time*(0.010+0.006*fi)*(i==1?-1.0:1.0))*N;
            float id=floor(u);
            float h=h21(float2(id,fi*7.3+1.0));
            float f=abs(fract(u)-0.5-(h-0.5)*0.5);
            for(int k=0;k<2;k++) {
                float h2=h21(float2(id+float(k)*31.0,fi*3.1+8.0));
                float v=lat*0.62-dir*run*(0.55+0.55*h2)*(1.0+0.22*fi)+h2*9.7;
                float cell=fract(v*(0.42+0.12*fi));
                cell=dir>0.0?cell:1.0-cell;
                float len=mix(3.4,1.5,clamp(spd,0.0,1.0));
                float tail=power(cell,len*2.2)*smoothstep(1.0,0.965,cell);
                float w=(0.030+0.018*h2)*(1.0+0.25*fi);
                float line=fall(-sq(f/(w*N*0.16)));
                L+=line*tail*(0.55+0.75*h2)*step(0.30-0.25*spd,h2);
                W+=fall(-sq(f/(w*N*0.07)))*power(cell,26.0)*smoothstep(1.0,0.985,cell)*step(0.45,h2);
            }
        }
        float edge_=smoothstep(1.0,0.86,abs(sn));
        float k=(0.45+0.85*spd)*edge_*(1.0-0.80*tm)*on;
        float wet=mix(0.55,1.0,in_);
        c+=(col*L*1.05+mix(col,float3(1.0),0.75)*W*1.15)*k*wet;
        float pole=fall(-sq((q.y-0.98)/0.20))*fall(-sq(q.x/0.30));
        c+=mix(col,float3(1.0),0.4)*pole*(0.30+0.55*spd)*on;
    }
    c*=1.0-0.50*tm;
    c+=mix(col,float3(1.0),0.5)*flash*(0.35+0.65*fall(-r*r*1.4));
    c=c/(1.0+0.22*max(max(c.r,c.g),c.b));
    c=lens(c,p,mix(col,float3(0.7,0.95,1.0),0.5));
    float a=smoothstep(1.002,0.996,r);
    return half4(half3(clamp(c,0.0,1.0)*a),half(a));
}
"""

/** Private DNS: loose questions go into the shield, one calm line comes out. */
internal const val LIVE_SHIELD = LIVE_NOISE + """
uniform float4 b;
uniform float sx;
uniform float on;
uniform float time;
uniform float3 col;
uniform float2 txt;
uniform float al;
half4 main(float2 xy) {
    float w=b.z-b.x,h=b.w-b.y;
    float y=(xy.y-(b.y+b.w)*0.5)/(h*0.5);
    float x=xy.x-b.x;
    float3 c=float3(0.0);
    float after=smoothstep(sx+20.0,sx-20.0,x);
    float calm_=smoothstep(txt.x-40.0,txt.x+10.0,xy.x)*smoothstep(txt.y+90.0,txt.y-10.0,xy.x);
    for(int i=0;i<7;i++) {
        float fi=float(i);
        float h0=h21(float2(fi,3.7));
        float ly=mix((h0*2.0-1.0)*0.80,(fi-3.0)*0.012,smoothstep(sx+w*0.55,sx+30.0,x));
        ly=mix(ly,(fi-3.0)*0.02,after);
        float wob=(1.0-after)*0.05*sin(x*0.02+fi*2.0+time*2.0);
        float d=abs(y-ly-wob);
        float u=fract(x/w*1.3+time*(0.16+0.10*h0)*mix(0.10,1.0,on)+h0*5.0);
        float t=power(1.0-u,9.0)*smoothstep(0.0,0.02,u);
        c+=(mix(float3(0.62,0.60,0.85),col,after)*(fall(-sq(d/0.035))*(0.05+1.1*t)+fall(-d/0.10)*0.16*t))*mix(0.25,1.0,on);
    }
    c*=1.0-0.86*calm_;
    float gl=fall(-abs(x-sx)/60.0)*fall(-y*y*1.2);
    c+=col*gl*0.30*on;
    return half4(half3(clamp(c,0.0,1.0)*al),half(clamp(max(max(c.r,c.g),c.b),0.0,1.0)*al));
}
"""

/**
 * One liquid body of black glass: the island, the panel and a drop joined without a seam. It is
 * drawn only while a panel opens, closes or follows the finger.
 */
internal const val LIVE_BODY = LIVE_NOISE + """
uniform float4 drop;
uniform float4 isl;
uniform float isr;
uniform float isw;
uniform float k;
uniform float4 lens;
uniform float lr;
uniform float lw;
uniform float3 wob;
uniform float wph;
uniform float3 col;
uniform float bev;
uniform float time;
uniform float alpha;
uniform float rough;
uniform float line;
half4 main(float2 p) {
    float s=0.0;
    float2 g=float2(0.0);
    float di=1e3;
    float2 gi=float2(0.0);
    if(isw>0.0) {
        float2 h=(isl.zw-isl.xy)*0.5,q=p-(isl.xy+isl.zw)*0.5,u=abs(q)-h+isr;
        float o=length(max(u,0.0));
        float d=o+min(max(u.x,u.y),0.0)-isr;
        float2 n=(u.x>0.0&&u.y>0.0)?max(u,0.0)/max(o,0.001)*sign(q):(u.x>u.y?float2(sign(q.x),0.0):float2(0.0,sign(q.y)));
        float e=fall(clamp(-d/k,-30.0,30.0))*isw;
        s+=e;
        g+=n*e;
        di=d;
        gi=n;
    }
    if(lens.z>1.0) {
        float2 q=p-lens.xy;
        float2 u=abs(q)-lens.zw+lr;
        float o=length(max(u,0.0));
        float a=atan(q.y,q.x);
        float d=o+min(max(u.x,u.y),0.0)-lr-min(lens.z,lens.w)*(wob.x*cos(2.0*a+3.1416)+wob.y*cos(3.0*a+wph)+wob.z*cos(5.0*a-wph*1.7));
        float2 n=(u.x>0.0&&u.y>0.0)?u/sqrt(o*o+0.05*lr*lr)*1.025*sign(q):(u.x>u.y?float2(sign(q.x),0.0):float2(0.0,sign(q.y)));
        float e=fall(clamp(-d/k,-30.0,30.0))*lw;
        s+=e;
        g+=n*e;
    }
    if(drop.z>0.5) {
        float4 b=drop;
        float2 q=(p-b.xy)*float2(1.0,b.w);
        float l=length(q);
        float e=fall(clamp(-(l-b.z)/k,-30.0,30.0));
        s+=e;
        g+=q/sqrt(l*l+0.16*b.z*b.z)*1.077*float2(1.0,b.w)*e;
    }
    if(s<1e-9) return half4(0.0);
    float f=-k*log(s);
    g/=s;
    if(isw>0.0) {
        float u=smoothstep(-6.0,40.0,p.y-(isl.y+isl.w)*0.5);
        f=mix(di,f,u);
        g=mix(gi,g,u);
    }
    if(f>40.0) return half4(0.0);
    float gl=length(g);
    float in_=clamp(-f/bev,0.0,1.0);
    float m=1.0-in_;
    float2 n=g*m*m;
    float z=sqrt(max(0.0,1.0-dot(n,n)));
    float mm=power(1.0-clamp(-f/46.0,0.0,1.0),3.2);
    float sw=0.0;
    if(rough>0.0) {
        float2 q=p/118.0;
        q+=0.55*float2(sin(q.y*1.3+time*2.1),cos(q.x*1.1-time*1.7));
        float2 h=float2(cos(q.x*1.5+q.y*0.7-time*3.1)+0.6*cos(q.x*0.8-q.y*2.1+time*2.4),0.8*cos(q.y*1.7-q.x*0.5-time*3.6)-0.7*cos(q.x*0.9-q.y*1.9+time*2.2));
        n+=h*rough*0.17*(0.45+0.55*in_);
        if(lens.z>1.0) {
            float2 q2=p-lens.xy;
            float l=length(q2);
            n+=q2/sqrt(l*l+900.0)*cos(l/30.0-time*17.0)*rough*0.13*fall(-l/230.0);
        }
    }
    float3 r=reflect(float3(0.0,0.0,-1.0),normalize(float3(n,z+0.02)));
    float lamp=power(max(dot(r,normalize(float3(-0.55,-0.72,0.42))),0.0),14.0)+0.35*power(max(dot(r,normalize(float3(0.70,0.55,0.30))),0.0),18.0);
    float band=fall(-sq((r.y+0.22+0.20*r.x)/0.24))*(1.0-abs(r.z)*0.75);
    float3 c=float3(0.004,0.010,0.014)*(1.0+2.0*in_)+float3(0.86,0.97,1.0)*lamp*0.95+mix(col,float3(0.6,0.95,1.0),0.25)*(band*0.20+mm*0.46);
    if(rough>0.0) {
        float y=r.y+0.28*r.x;
        float e2=fall(-sq((y+0.34)/0.16)),e1=fall(-sq((y-0.30)/0.075)),e3=fall(-sq((y+0.66)/0.09));
        c+=(mix(col,float3(0.10,0.28,1.0),0.55)*e2*(0.45+0.45*e2)+mix(col,float3(0.7,0.97,1.0),0.5)*e1*0.72+float3(0.85,0.98,1.0)*e3*0.55)*rough*smoothstep(0.0,0.10,in_+0.04);
    }
    if(isw>0.0) c*=mix(1.0,smoothstep(-6.0,34.0,di),step(0.0,1.0));
    float rim=fall(-sq((f+2.2)/1.9));
    c+=mix(col,float3(1.0),0.30)*rim*line;
    float a=smoothstep(0.9,-0.9,f);
    float out_=fall(-max(f,0.0)/10.0)*0.30*line*step(0.0,f);
    float A=clamp(a,0.0,1.0)*alpha;
    float3 o=clamp(c,0.0,1.0)*A+col*out_*(1.0-a)*alpha;
    return half4(half3(o),half(clamp(A,0.0,1.0)));
}
"""
