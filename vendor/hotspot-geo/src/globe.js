import {
  AdditiveBlending, BufferGeometry, CanvasTexture, Color, Float32BufferAttribute,
  Group, Line, Mesh, NormalBlending, OrthographicCamera, Points, Scene, ShaderMaterial,
  SphereGeometry, Vector3, WebGLRenderer
} from 'three'
import { focusFrame } from './boundaries.js'

const rad = Math.PI/180
const coord = 'projectionMatrix * modelViewMatrix * vec4(position, 1.0)'

export function mountGlobe(root,canvas,mask,baseScale,project,host) {
  const gl = canvas.getContext('webgl2',{alpha:true,antialias:true,powerPreference:'low-power'})
  if (!gl) throw new Error('WebGL unavailable')
  const renderer = new WebGLRenderer({canvas,context:gl,alpha:true,antialias:true})
  const scene = new Scene()
  const camera = new OrthographicCamera(-2,2,1,-1,.1,30)
  camera.position.z=6
  const world = new Group()
  const planet = new Group()
  scene.add(world)
  world.add(planet)
  const texture = new CanvasTexture(mask)
  texture.flipY=false
  const patch={
    region:{value:texture}, east:{value:new Vector3()}, north:{value:new Vector3()}, front:{value:new Vector3()},
    magnification:{value:0}, zoom:{value:1}, focusAmount:{value:0}
  }
  const time={value:0}, ratio={value:1}, daylight={value:0}
  const adaptBlending=[]
  const globe = new Mesh(new SphereGeometry(1,112,72),new ShaderMaterial({
    uniforms:{atlas:{value:texture},time,daylight,...patch},
    vertexShader:`
      varying vec3 p,n;
      uniform float focusAmount;
      void main(){
        p=position;
        n=normalize(normalMatrix*normal);
        gl_Position=${coord};
        // Move from the overview sphere to a projection onto the local tangent plane.
        // The horizon moves past all four edges without stretching the canvas.
        vec4 center=projectionMatrix*modelViewMatrix*vec4(0.,0.,0.,1.);
        float w=mix(1.,n.z,focusAmount);
        gl_Position.xy+=center.xy*(w-1.);
        gl_Position.z*=w;
        gl_Position.w=w;
      }`,
    fragmentShader:`
      uniform sampler2D atlas,region;
      uniform float time,daylight,magnification,zoom,focusAmount;
      uniform vec3 east,north,front;
      varying vec3 p,n;
      vec2 lattice(vec2 coord) {
        vec2 cell=coord*vec2(396.,198.);
        vec2 g=abs(fract(coord*vec2(24.,12.)+0.5)-0.5);
        float grid=1.-smoothstep(0.,.018,min(g.x,g.y));
        float dotMask=1.-smoothstep(.13,.42,length(fract(cell)-.5));
        return vec2(mix(dotMask,.235,smoothstep(.4,1.,length(fwidth(cell)))),grid);
      }
      void main(){
        vec3 dir=normalize(p), N=normalize(n);
        vec2 uv=vec2(0.5+atan(dir.x,dir.z)/6.283185,0.5-asin(dir.y)/3.141593);
        float fresnel=1.0-max(N.z,0.0);
        float light=clamp(dot(N,normalize(vec3(-0.58,0.65,0.7))),0.,1.);
        // Crossfade fixed detail levels so the dots stay anchored during zoom.
        float level=log2(max(1.,zoom));
        vec2 coord=uv*exp2(floor(level));
        vec2 pattern=mix(lattice(coord),lattice(coord*2.),smoothstep(0.,1.,fract(level)));
        float dots=pattern.x,grid=pattern.y;
        float land=texture2D(atlas,uv).a;
        float sweep=pow(max(0.,cos(uv.x*6.283+time*.55)),18.);
        vec3 col=vec3(.006,.038,.138)+vec3(.01,.093,.245)*light;
        col+=vec3(.02,.12,.2)*(grid*.65+dots*.4);
        col+=land*(vec3(.02,.206,.425)+vec3(.44,.95,1.)*dots)*(light*.65+.48+sweep*.32);
        col+=vec3(.035,.35,.86)*pow(fresnel,2.1);
        col+=vec3(.45,.94,1.)*pow(fresnel,7.);
        vec3 morning=vec3(.025,.105,.449)+light*vec3(.025,.29,.366);
        morning+=vec3(.035,.135,.18)*(grid*.8+dots*.45);
        morning+=land*(vec3(.16,.43,.52)+vec3(.74,.66,.85)*dots)*(.58+.47*light+.2*sweep);
        morning+=vec3(.15,.43,.49)*pow(fresnel,2.)+vec3(.78,.98,1.)*pow(fresnel,8.);
        vec3 color=mix(col,morning,daylight);
        if (magnification>0.) {
          // Sample in planet space, so the glow stays on the terrain throughout a camera flight.
          vec2 local=vec2(dot(dir,east),-dot(dir,north))*magnification;
          vec3 area=texture2D(region,.5+.5*local).rgb;
          area*=step(0.,dot(dir,front))*step(max(abs(local.x),abs(local.y)),1.);
          vec3 base=color;
          vec3 terrain=mix(vec3(.017,.069,.16),vec3(.055,.22,.48),daylight);
          terrain+=vec3(.048,.105,.17)*light+vec3(.038,.105,.17)*grid*.45;
          terrain+=land*(vec3(.02,.115,.22)+vec3(.16,.42,.58)*dots);
          color=mix(color,terrain,focusAmount*.92);
          float shine=1.-smoothstep(.05,.88,length(local*.72));
          vec3 fill=mix(vec3(.015,.40,.60),vec3(.03,.85,.93),shine*.87+local.x*.18);
          fill+=vec3(.16,.31,.46)*(dots+.32*grid);
          color=mix(color,fill,area.r*.91);
          float line=smoothstep(.30,.84,area.g);
          color=mix(color,mix(vec3(.33,.84,1.),vec3(.01,.26,.46),area.r),min(.6,area.g*1.5));
          color+=vec3(1.,.6,.12)*area.b*1.85;
          color=mix(color,vec3(1.,.85,.38),line);
          color+=vec3(.14,.22,.28)*line;
          color=mix(base,color,smoothstep(0.,.37,focusAmount));
        }
        gl_FragColor=vec4(color,1.);
      }`
  }))
  planet.add(globe)

  // The paths illustrate connectivity. They do not encode the origin of a news item.
  const lane={path:[],phase:[]}
  function arc(vertices,index) {
    const geometry=new BufferGeometry().setFromPoints(vertices)
    const phase=vertices.map((_,i)=>i/(vertices.length-1))
    geometry.setAttribute('phase',new Float32BufferAttribute(phase,1))
    lane.path.push(...vertices)
    lane.phase.push(...phase.map(t=>t-index*.374))
    const material=new ShaderMaterial({
      transparent:true,depthWrite:false,blending:AdditiveBlending,
      uniforms:{time,daylight,offset:{value:index*.374},tint:{value:new Color(index%3===0?'#9eb3ff':'#50e8ff')},
        base:{value:.5}},
      vertexShader:`attribute float phase; varying float t; void main(){t=phase;gl_Position=${coord};}`,
      fragmentShader:`
        varying float t;uniform float time,offset,base,daylight;uniform vec3 tint;
        void main(){
          float d=fract(time*.28+offset-t);
          vec3 ink=mix(tint,vec3(.03,.35,.94),daylight);
          gl_FragColor=vec4(ink+vec3(.4)*exp(-d*65.),base+1.5*exp(-d*21.));
        }`
    })
    adaptBlending.push(material)
    rings.add(new Line(geometry,material))
  }
  const rings=new Group()
  world.add(rings)
  ;[[-.32,.21,1.39],[.27,.34,1.31],[-.37,.2,1.447],[-.57,-.38,1.26]].forEach(([tilt,angle,r],i)=>{
    arc(Array.from({length:257},(_,j)=>{
      const t=j*Math.PI/128
      return new Vector3(r*Math.cos(t),r*angle*Math.sin(t),r*Math.sin(t))
        .applyAxisAngle(new Vector3(0,0,1),tilt)
    }),i)
  })
  // The orbital lights share one draw call. Only real locations get surface pins.
  {
    const geometry=new BufferGeometry().setFromPoints(lane.path)
    geometry.setAttribute('phase',new Float32BufferAttribute(lane.phase,1))
    const material=new ShaderMaterial({
      transparent:true,depthWrite:false,blending:AdditiveBlending,
      uniforms:{time,daylight,ratio,outer:{value:1}},
      vertexShader:`
        attribute float phase;
        uniform float time,ratio,outer;
        varying float power;
        void main(){
          float distanceAlongPath=fract(time*.28-phase);
          power=exp(-distanceAlongPath*66.);
          gl_PointSize=ratio*(14.+7.*outer)*power;
          gl_Position=power<.08 ? vec4(2.,2.,2.,1.) : ${coord};
        }`,
      fragmentShader:`
        varying float power;
        uniform float daylight,outer;
        void main(){
          float r=length(gl_PointCoord-.5);
          vec3 ink=mix(vec3(.42,1.,.94),vec3(.2,.82,1.),outer);
          ink=mix(ink,vec3(.02,.24,.98),daylight*outer);
          gl_FragColor=vec4(ink+.65*exp(-r*18.),(exp(-r*8.)+1.-smoothstep(.02,.16,r))*power);
        }`
    })
    adaptBlending.push(material)
    rings.add(new Points(geometry,material))
  }
  function sparks(parent,vertices,size,alpha) {
    const points=new BufferGeometry().setFromPoints(vertices)
    points.setAttribute('seed',new Float32BufferAttribute(vertices.map((_,i)=>i*.739),1))
    const material=new ShaderMaterial({
      transparent:true,depthWrite:false,blending:AdditiveBlending,
      uniforms:{time,ratio,size:{value:size},opacity:{value:alpha},daylight,sky:{value:parent===scene?1:0}},
      vertexShader:`
        attribute float seed;uniform float time,ratio,size;varying float pulse;
        void main(){
          pulse=.75+.25*cos(time*2.+seed*41.);
          gl_PointSize=size*ratio*pulse;
          gl_Position=${coord};
        }`,
      fragmentShader:`
        uniform float opacity,daylight,sky;varying float pulse;
        void main(){
          float r=length(gl_PointCoord-.5);
          float glow=exp(-r*8.)*1.15+1.-smoothstep(.03,.13,r);
          vec3 ink=mix(vec3(.47,.94,1.),vec3(.04,.4,.88),daylight*sky);
          gl_FragColor=vec4(ink,glow*opacity*pulse);
        }`
    })
    if (parent===scene) adaptBlending.push(material)
    parent.add(new Points(points,material))
  }
  const noise=i=>Math.sin(i*214.91)*.5+.5
  sparks(scene,Array.from({length:650},(_,i)=>new Vector3(
    (noise(i*i+3)-.5)*3.8,(noise(i*63+8)-.5)*2.2,-2-noise(i)
  )),4.3,.94)
  const reduce = matchMedia('(prefers-reduced-motion: reduce)')
  let paused=false, frozen=false, selected=null, transition=null
  const still=()=>paused || reduce.matches
  let visible=false, stopped=false, last=0, frame=0, target=0, drift=0
  let width=0, height=0
  let current, outline, manual, viewChanged=false
  const overview=()=>({
    pitch:manual?.pitch ?? .46,yaw:manual?.yaw ?? (-104*rad+Math.sin(time.value*.105)*.32+drift),
    radius:height*baseScale()*.5,x:width*.5,y:height*.432,focus:0
  })
  // Manual orientation belongs to the overview, including the destination of a return flight.
  // Rotate the planet and the geographic labels through the same view, even with animation paused.
  function turn(dx,dy,keyboard=false) {
    if (selected || transition || stopped || !height) return
    const view=overview()
    const step=keyboard ? rad : Math.PI/(2*view.radius)
    manual={
      yaw:(view.yaw+dx*step)%(2*Math.PI),
      pitch:Math.max(-Math.PI/2,Math.min(Math.PI/2,view.pitch+dy*step))
    }
    viewChanged=true
    if (!frame) frame=requestAnimationFrame(draw)
  }
  function resetView() {
    if (selected || transition) return
    manual=undefined
    target=drift=0
    time.value=0
    sync()
  }
  function homeInPane() {
    const home=host.getBoundingClientRect(), pane=root.getBoundingClientRect()
    const x=home.left+home.width*.5-pane.left, y=home.top+home.height*.432-pane.top
    if (height<400 || x<=0 || x>=width || y<=0 || y>=height) return overview()
    return {...overview(),x,y,radius:home.height*baseScale()*.5}
  }
  function flyBack(done) {
    if (!selected || !current || stopped || still() || !visible || document.hidden) return false
    if (!transition?.done) {
      transition={from:current,start:performance.now(),duration:360,to:homeInPane(),done}
      root.setAttribute('data-returning','')
      sync()
    }
    return true
  }
  function focus(place,area) {
    // A late outline must not cancel a return flight and its close callback.
    if (selected?.id===place?.id && (outline===area || transition?.done)) return
    if (place && selected && area && outline?.id===area.id && !transition?.done) {
      // Switching cities should update the selection, not move the province under the pointer.
      selected=place
      sync()
      return
    }
    const samePlace=place && selected?.id===place.id
    const entering=place && !selected
    frozen=false
    selected=place
    outline=area
    patch.magnification.value=area?.zoom || 0
    if (patch.region.value!==texture) patch.region.value.dispose()
    patch.region.value=texture
    if (area) {
      for (const key of ['east','north','front']) patch[key].value.fromArray(area[key])
      // Atlas and patch have different dimensions. WebGL2 texture storage cannot be resized.
      patch.region.value=new CanvasTexture(area.mask)
      patch.region.value.flipY=false
    }
    resize(false)
    // The asynchronously loaded outline can update the destination mid-flight.
    // Retain the original screen-space origin and clock instead of starting over.
    if (!samePlace || transition?.done) {
      root.removeAttribute('data-returning')
      const from=entering ? homeInPane() : (current || overview())
      transition=place ? {from,start:performance.now(),duration:entering?720:460} : null
    }
    sync(true)
  }
  function viewAt(now) {
    const to=transition?.to || (selected ? focusFrame(selected,outline,width,height) : overview())
    if (!transition) return to
    const {from,start,duration}=transition
    const t=still()?1:Math.max(0,Math.min(1,(now-start)/duration))
    if (t===1) {
      transition=null
      return to
    }
    // Align the camera before the last part of the logarithmic zoom, especially
    // for small districts reached from the other side of the globe.
    const f=t*t*(3-2*t)
    const turn=from.radius<to.radius ? 1-(1-f)**2 : f*f
    const delta=to.yaw-from.yaw
    return {
      pitch:from.pitch+(to.pitch-from.pitch)*turn,
      yaw:from.yaw+Math.atan2(Math.sin(delta),Math.cos(delta))*turn,
      radius:from.radius*(to.radius/from.radius)**f,
      x:from.x+(to.x-from.x)*f, y:from.y+(to.y-from.y)*f,
      focus:from.focus+(to.focus-from.focus)*f
    }
  }
  function draw(now) {
    frame=0
    if(stopped||!visible||document.hidden||!width||!height) return
    if (!transition && !viewChanged && now-last<33 && last && !still()) { frame=requestAnimationFrame(draw); return }
    viewChanged=false
    const dt=Math.min((now-last)/1000,.06)
    last=now
    if (!still()) {
      if (!selected && !transition && !frozen) {
        time.value+=dt
        drift+=(target-drift)*.055
      }
      rings.rotation.z=Math.sin(time.value*.17)*.054
      rings.rotation.y=drift*.28
    }
    const onReturn=transition?.done
    current=viewAt(now)
    const {pitch,yaw,radius,x,y,focus}=current
    const scale=baseScale()
    camera.zoom=2*radius/(height*scale)
    camera.updateProjectionMatrix()
    planet.rotation.set(pitch,yaw,0,'XYZ')
    rings.visible=focus<.04 && camera.zoom<1.2
    patch.zoom.value=radius/345
    patch.focusAmount.value=focus
    world.position.set((x*2-width)/height/camera.zoom,(1-y*2/height)/camera.zoom,0)
    world.scale.setScalar(scale)
    renderer.render(scene,camera)
    root.toggleAttribute('data-flying',!!transition)
    project(width,height,current)
    if (onReturn && !transition) {
      root.removeAttribute('data-returning')
      onReturn()
    }
    if (transition || (!still() && !selected && !frozen)) frame=requestAnimationFrame(draw)
  }
  function sync(immediate=false) {
    cancelAnimationFrame(frame)
    last=0
    if(document.hidden || !visible || stopped) return
    // Changing a WebGL drawing buffer clears it. Present its new contents before
    // the browser composites the relocated canvas, including on the return trip.
    if (immediate===true) draw(performance.now())
    else frame=requestAnimationFrame(draw)
  }
  function resize(redraw=true) {
    const {clientWidth:w,clientHeight:h}=root
    if (!w||!h || (w===width && h===height)) return
    width=w; height=h
    const aspect=w/h
    camera.left=-aspect
    camera.right=aspect
    camera.updateProjectionMatrix()
    ratio.value=Math.min(devicePixelRatio,1.75)
    if (renderer.getPixelRatio()!==ratio.value) renderer.setPixelRatio(ratio.value)
    renderer.setSize(w,h,false)
    if (redraw) sync(true)
  }
  const observer=new IntersectionObserver(([entry])=>{visible=entry.isIntersecting;sync()})
  const resizer=new ResizeObserver(resize)
  function applyTheme(dark) {
    daylight.value=dark ? 0 : 1
    for (const material of adaptBlending) material.blending=dark ? AdditiveBlending : NormalBlending
    sync()
  }
  const move=e=>{
    if(still() || selected || manual || frozen || e.pointerType!=='mouse') return
    const box=host.getBoundingClientRect()
    target=((e.clientX-box.left)/box.width-.5)*.95
  }
  const reset=()=>{target=0}
  observer.observe(root)
  resizer.observe(root)
  resize()
  host.addEventListener('pointermove',move)
  host.addEventListener('pointerleave',reset)
  document.addEventListener('visibilitychange',sync)
  reduce.addEventListener('change',sync)
  function dispose(){
    if(stopped) return
    stopped=true
    if (transition?.done) transition.done()
    cancelAnimationFrame(frame)
    observer.disconnect()
    resizer.disconnect()
    host.removeEventListener('pointermove',move)
    host.removeEventListener('pointerleave',reset)
    document.removeEventListener('visibilitychange',sync)
    reduce.removeEventListener('change',sync)
    scene.traverse(obj=>{obj.geometry?.dispose();obj.material?.dispose()})
    texture.dispose()
    if (patch.region.value!==texture) patch.region.value.dispose()
    renderer.dispose()
  }
  return { dispose, focus, flyBack, sync, applyTheme, turn, resetView,
    freeze(value) { if (!selected) { frozen=value; sync() } }, pause(value) { paused=value; sync() } }
}
