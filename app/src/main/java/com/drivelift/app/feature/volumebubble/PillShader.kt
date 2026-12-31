package com.drivelift.app.feature.volumebubble

import android.os.Build
import com.drivelift.app.ui.LiveShader
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * The approved AGSL body program for the two-part edge pill (APPENDIX 1, unchanged).
 * Every shader runs through [LiveShader] with a plain canvas fallback in `PillDrawing.kt`.
 */
internal const val PILL_BODY_AGSL = """
float fall(float x) {
    return exp(clamp(x,-60.0,60.0));
}
float power(float x,float y) {
    return exp2(max(log2(max(x,0.000001))*y,-80.0));
}
float sq(float x){ return x*x; }
uniform float2 ctr; uniform float R; uniform float side; uniform float time; uniform float lvl; uniform float slosh; uniform float mute; uniform float sil; uniform float up; uniform float dp; uniform float lw; uniform float see; uniform float thin; uniform float3 teal;
float g1(float x,float w){ return fall(-sq(x/w)); }
float cup(float2 u){ float rr=.27; float2 q=float2(abs(u.x)-(.935-rr),u.y-(.755+.030*(1.-u.x*u.x)-rr)); return length(max(q,float2(0.)))+min(max(q.x,q.y),0.)-rr; }
half4 main(float2 xy){ float2 u=(xy-ctr)/R; u.x*=side; float L=2.64; float2 q=float2(u.x,u.y-clamp(u.y,-L,L)); float d=length(q); if(d>1.05) return half4(0.); float2 n=q/max(d,.001); float2 m=q*1.06; float ax=abs(u.x); float px=1./R;
 float ds=cup(u); float upr=smoothstep(px,-px,ds)*(1.)+0.; upr=max(upr,smoothstep(.40,.38,u.y)); float3 c=float3(.014,.024,.034); float cap=smoothstep(-L+.5,-L-.4,u.y);
 float3 cy=float3(0.,.90,.95), wt=float3(.80,.88,.93), vi=float3(.66,.40,.86); float3 red=float3(1.,.27,.27);
 // ---------------- upper chamber: clear dark glass, soft light at its shoulder
 float3 U=c; float in1=1.-smoothstep(.845,.872,d); U+=wt*.05*fall(-(.86-min(ax,.86))/.22)*in1;
 float hd=max(dot(m*1.10,normalize(float2(-.66,-.75))),0.); float sh=power(min(hd*1.10,1.),7.); U+=float3(.93,.95,.98)*cap*in1*(sh*g1(d-.80,.145)*.64+power(hd,3.)*fall(-(.85-min(d,.85))/.34)*.24); float s2=power(max(dot(n,normalize(float2(.55,-.84))),0.),5.); U+=wt*s2*cap*smoothstep(.45,.84,d)*in1*.16;
 U+=wt*(g1(u.x+.80,.055)*.24+g1(u.x-.815,.03)*.13)*smoothstep(-3.0,-2.4,u.y)*in1;
 // ---------------- liquid: calm, flat surface seen a little from above
 float top=mix(.60,-2.72,lvl)-1.0*smoothstep(.84,1.,lvl); float e=max(0.,1.-sq(u.x/.925)); e=mix(e,sqrt(e),.35); float wv=slosh*u.x*.42+.007*sin(u.x*2.6+time*1.3)*(1.-u.x*u.x); float yf=top+wv+.078*e, yb=top+wv-.050*e; float on=smoothstep(.0,.03,lvl)*(1.-smoothstep(.918,.932,ax)); float body=smoothstep(-px,px,u.y-yf)*smoothstep(px,-px,ds+.050)*on;
 float span=max(.71-top,.05); float v=(u.y-top)/span; float x=u.x; float di=-ds-.050; // distance to the vessel's wall and floor
 float in3=smoothstep(.028,.050,di); float sb=mix(.34,1.,in3)*fall(-max(di-.045,0.)/.115); float cb=fall(-max(.70-u.y,0.)/.20);
 float s=.20+.03*sin(time*.6); s+=sb*(1.45+.12*sin(u.y*1.3+time*.5)); s+=cb*(.16+.75*smoothstep(.35,.9,ax)); s+=fall(-max(u.y-yf,0.)/.16)*.08;
 float x5=x*x*x*x*x; float vA=.42-.29*x-.42*x5+.03*sin(time*.55+x*2.2); float vB=.865-.055*cos((x+.18)*3.0)-.16*x*x*x*x*step(0.,x)+.07*x*x*step(x,0.)+.018*sin(time*.47+x*2.8+1.); float vC=.955-.035*x+.012*sin(time*.4+x*3.4+2.);
 float ka=span/sqrt(1.+sq(span*(.27+2.2*x*x*x*x))); float dA=(v-vA)*ka,dB=(v-vB)*span*.92,dC=(v-vC)*span; float lwv=.0085*lw;
 float edge=.45+.75*smoothstep(.15,.85,ax); s+=(g1(dA,lwv)*.50+fall(-max(dA,0.)/.22)*step(0.,dA)*.11+g1(dB,lwv)*.46+fall(-max(dB,0.)/.14)*step(0.,dB)*.10+g1(dC,lwv)*.40)*edge;
 s+=up*.22; float3 B=(teal*1.02+float3(0.,.0,.03))*(1.-fall(-s*1.25))*.98+float3(0.,.004,.012); B+=float3(.10,.10,.10)*sb*in3*.25; U=mix(U,B,body);
 float disc=smoothstep(-px,px,u.y-yb)*smoothstep(px,-px,u.y-yf)*on; U=mix(U,teal*(.50+.26*smoothstep(.3,.9,ax)),disc*.92); float3 tl=mix(teal,float3(.75,1.,1.),.40); U+=tl*(g1(u.y-yf,.0095*lw)*.80+g1(u.y-yf-.030*e,.007*lw)*.20+g1(u.y-yb,.008*lw)*.55)*on; U+=teal*fall(-max(yb-u.y,0.)/.24)*step(u.y,yb)*(.07+.30*fall(-(.92-min(ax,.92))/.13))*on;
 // ---------------- lower chamber: near black, violet light in the far corner
 float in2=1.-smoothstep(.895,.92,d); float3 D=c+float3(.012,.018,.022); float wd=.905-min(d,.905); float low=smoothstep(1.3,3.0,u.y); float vd=smoothstep(-.10,.95,dot(m,normalize(float2(-.80,.60)))); float gd=smoothstep(-.1,.95,dot(m,normalize(float2(.62,.78))));
 D+=vi*vd*low*(fall(-wd/.13)*.36+fall(-wd/.40)*.27)*(1.+.12*sin(time*.7)+.45*dp); D+=vi*fall(-wd/.10)*smoothstep(0.,-.5,u.x)*(1.-low)*.16; D+=float3(.42,.56,.66)*gd*low*(fall(-wd/.12)*.34+fall(-wd/.35)*.13); D+=float3(.42,.56,.66)*fall(-wd/.07)*smoothstep(0.,.5,u.x)*.13;
 D+=wt*.17*fall(-length((u-float2(-.80,1.02))*float2(1.,.55))/.20);
 D+=cy*fall(-length((u-float2(.62,1.925))*float2(1.,.8))/.36)*(.12+.18*dp); float bot=smoothstep(2.2,3.3,u.y); D+=mix(mix(wt,vi,.12)*.62,mix(wt,vi,.72),smoothstep(.55,-.5,u.x))*g1(d-.898,.0105*lw)*(.16+.40*bot*mix(.62,1.,smoothstep(.6,-.2,u.x)));
 D=mix(c,D,max(in2,g1(d-.898,.0105*lw)));
 c=mix(D,U,upr);
 // ---------------- the floor of the vessel: two fine curves
 float hw=smoothstep(.40,.62,u.y)*(1.-smoothstep(.945,.965,d)); c*=1.-.70*g1(ds-.002,.022)*hw; c+=mix(mix(wt,vi,.35),mix(wt,cy,.35),smoothstep(-.7,.8,u.x))*g1(ds-.020,.0095*lw)*.80*hw; c+=wt*g1(ds-.045,.007*lw)*.22*hw; c+=mix(teal,wt,.30)*g1(ds+.046,.0085*lw)*(.20+.55*on*smoothstep(0.,.05,lvl))*hw;
 // ---------------- the double wall, and the thin light in it
 float w0=smoothstep(.915,.94,d); c=mix(c,float3(.012,.018,.026),w0*.90); float sway=.16*sin(time*.42); float tr=dot(n,normalize(float2(.62+sway,-.78))); float cw=smoothstep(-.02,.70,tr)*mix(1.,.20,smoothstep(-3.05,-1.7,u.y))*(1.-.7*smoothstep(-.5,2.5,u.y)); float vw=smoothstep(.15,.95,dot(n,normalize(float2(-.72,.70))))*smoothstep(1.,2.6,u.y);
 c+=wt*g1(d-.984,.0085*lw)*(.34+.22*smoothstep(.2,1.,-tr)); c+=wt*g1(d-.915,.0065*lw)*.20*upr; c+=wt*g1(d-.866,.006*lw)*.11*upr*(1.-body);
 float3 lc=cy; float mr=mute*(sil>.0?mix(1.,smoothstep(-1.55,-1.45,u.y),sil):1.); lc=mix(cy,red,mr); float lit=mix(cw,max(cw,1.)*upr,mute); float lwm=lw*mix(1.,2.1,mute); c+=mix(mix(wt,cy,.25)*.50,mix(lc,wt,.12),min(lit*1.1,1.))*g1(d-.950,.0100*lwm)*(.50+.55*lit+.4*up*cw); c+=lc*lit*fall(-abs(d-.950)/.030)*(.26+.25*mute+.3*up); c+=vi*vw*(g1(d-.950,.009*lw)*.30+fall(-abs(d-.95)/.05)*.13);
 float a=smoothstep(1.+px*.8,1.-px*.8,d); c=clamp(c,0.,1.); return half4(half3(c*a*see),half(a*see)); }
"""

internal const val PILL_TIME_WRAP_S = (200.0 * PI).toFloat()

/** Wraps shader time at 200*PI so no speed with at most two decimals jumps. */
internal fun wrapPillTime(seconds: Float): Float {
    val wrapped = seconds % PILL_TIME_WRAP_S
    return if (wrapped < 0f) wrapped + PILL_TIME_WRAP_S else wrapped
}

/** Line width factor: 1.45 at R = 20 dp, scaled inversely with R, never under 1. */
internal fun pillLineWidth(rDp: Float): Float = maxOf(1f, 1.45f * 20f / rDp.coerceAtLeast(1f))

/** Damped wave added after a volume step: 0.45 * exp(-2.4 t) * sin(8 t). */
internal fun pillSlosh(elapsedSec: Float): Float =
    if (elapsedSec <= 0f || elapsedSec > 3f) 0f else (0.45 * exp(-2.4 * elapsedSec) * sin(8.0 * elapsedSec)).toFloat()

/** Creates the compiled pill AGSL program on Android 13+, or null where unavailable. */
internal fun createPillShader(): LiveShader? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) runCatching { LiveShader(PILL_BODY_AGSL) }.getOrNull() else null
