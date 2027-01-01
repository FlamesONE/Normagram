package org.telegram.utils.recorder.normagram;

final class ShadowFusion {
    // Keep history in the original transfer curve so the lift is only applied once.
    static final String ACCUMULATE="""
        precision highp float;
        varying vec2 vTextureCoord;
        uniform sampler2D sTexture, history, field;
        uniform float valid;
        vec4 flow(vec2 uv) {return (texture2D(field,uv)*255.-128.)/1280.;}
        void main() {
            vec2 uv=vTextureCoord;
            vec3 now=texture2D(sTexture,uv).rgb;
            vec2 back=flow(uv).zw, prev=uv+back;
            vec4 old=texture2D(history,prev);
            vec3 delta=abs(now-old.rgb);
            float error=max(delta.r,max(delta.g,delta.b));
            float match=valid*(1.-smoothstep(.030,.088,error));
            match*=1.-smoothstep(.65,2.25,length(back+flow(prev).xy)*640.);
            if (min(prev.x,prev.y)<0. || max(prev.x,prev.y)>1.) match=0.;
            float weight=min(3.,old.a*4.)*match;
            gl_FragColor=vec4(mix(now,old.rgb,weight/(weight+1.)),.25*(weight+1.));
        }
        """;
    static final String TONE="""
        vec3 lift(vec3 c) {
            float y=dot(c,vec3(.2126,.7152,.0722));
            float peak=max(c.r,max(c.g,c.b));
            float amount=.66*(1.-smoothstep(.08,.60,y))*(1.-smoothstep(.48,.92,peak));
            return c*(1.+amount*smoothstep(.005,.055,y));
        }
        """;
}
