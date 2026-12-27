import { Vector3 } from 'three/src/math/Vector3.js'
import { Quaternion } from 'three/src/math/Quaternion.js'
import { MathUtils } from 'three/src/math/MathUtils.js'
import { groups } from './analysis.mjs'

// 单位球，镜头在 (0,0,4.6) 朝向原点。焦距由投影轮廓的半径反推。
const eye = 4.6
const focal = Math.sqrt(eye*eye - 1)
const scratch = new Vector3()
const tau = Math.PI * 2
const clamp = MathUtils.clamp

function project(point, view, out) {
  const {x,y,z} = scratch.copy(point).applyQuaternion(view.rotation)
  const scale = focal / (eye-z)
  out.x = view.cx + view.radius * x * scale
  out.y = view.cy - view.radius * y * scale
  out.depth = z
  out.scale = scale
  return out
}

// 滚轮对准球面上的一点时，让该处在缩放前后保持在指针下。
function direction(x,y,radius) {
  const d = Math.hypot(x,y)
  if (d < .1) return new Vector3(0,0,1)
  const a = Math.atan(Math.min(.998,d/radius)/focal)
  const t = Math.asin(eye*Math.sin(a)) - a
  return new Vector3(x/d*Math.sin(t),-y/d*Math.sin(t),Math.cos(t))
}
export function anchorZoom(rotation, x, y, radius, factor) {
  if (Math.hypot(x,y) > radius) return
  rotation.premultiply(new Quaternion().setFromUnitVectors(direction(x,y,radius), direction(x,y,radius*factor))).normalize()
}

const tilt = new Quaternion().setFromAxisAngle(new Vector3(0,0,1), -.31)
const mesh = []
function latLon(lat, lon) {
  return new Vector3(Math.cos(lat)*Math.sin(lon), Math.sin(lat), Math.cos(lat)*Math.cos(lon)).applyQuaternion(tilt)
}
for (let i = -5; i <= 5; i++) {
  mesh.push(Array.from({length:97}, (_, j) => latLon(i*Math.PI/12,j*tau/96)))
}
for (let i=0;i<12;i++) {
  mesh.push(Array.from({length:97}, (_, j) => latLon(j*tau/96,i*Math.PI/12)))
}

function shell(ctx, view, dark) {
  const {cx,cy,radius:r} = view
  const gradient = ctx.createRadialGradient(cx-r*.26,cy-r*.32,r*.06,cx,cy,r)
  const palette = dark
    ? ['#162f52','#152d4a','#1a395f','#244977']
    : ['#ffffff','#f1f7ff','#e2eeff','#cfdef7']
  for (const [i,f] of [0,.7,.94,1].entries()) gradient.addColorStop(f, palette[i])
  ctx.beginPath()
  ctx.arc(cx,cy,r,0,tau)
  ctx.fillStyle = gradient
  ctx.fill()
  ctx.lineWidth = 1.1
  ctx.strokeStyle = dark ? '#44689d' : '#b9cfee'
  ctx.stroke()
  // 细分的经纬曲线仅提供纵深参考，无地理含义。
  ctx.beginPath()
  const p = {}
  for (const line of mesh) {
    let pen = false
    for (const v of line) {
      project(v,view,p)
      if (p.depth < 1/eye) { pen=false; continue }
      if (pen) ctx.lineTo(p.x,p.y)
      else ctx.moveTo(p.x,p.y)
      pen=true
    }
  }
  ctx.strokeStyle = dark ? '#98c7ff29' : '#6997cd33'
  ctx.lineWidth = .8
  ctx.stroke()
}

function disc(ctx, p, size, color, opacity, rim) {
  ctx.globalAlpha = opacity
  ctx.beginPath()
  ctx.arc(p.x,p.y,size,0,tau)
  ctx.fillStyle = color
  ctx.fill()
  if (rim) { ctx.strokeStyle=rim; ctx.lineWidth=1.45; ctx.stroke() }
}

// 标注使用朝向镜头的原生按钮。优先保留焦点、分类和高频词，球背只绘制淡色节点。
function labels(scene, view, buttons) {
  const {w,h,radius,zoom} = view
  const small = w < 540
  const diameter = radius*2/zoom
  const base = clamp(diameter/610, .67,1.18)
  const scale = base * clamp(zoom ** .4,.78,1.32)
  const ordered = [...scene.nodes].sort((a,b)=>score(b)-score(a))
  const boxes = []
  function score(n) {
    return (n.main ? 100 : n.paired ? 60 : n.type==='category' ? 35 : 0) + n.depth * .88 + n.power * 1.3
  }
  for (const n of ordered) {
    const el = buttons.get(n.id)
    const hub = n.type==='category' || n.main
    n.r = hub ? Math.max(small ? 24 : 25.5,(n.main ? 40 : 24+6*n.power)*n.scale*scale) : (4.4+6.8*n.power)*n.scale*scale
    n.label = false
    if (!el) continue
    const {x,y,r} = n
    const font = hub ? clamp(r*.385,small?10:11,16) : clamp(Math.round(10.3+base*2+n.power*2.4+zoom*.64),small?11:12,16)
    const text = n.caption || n.name
    const span = Array.from(text).reduce((sum,c)=>sum+(c.charCodeAt(0)>255 ? 1 : .91),0)
    const tagWidth = Math.min(140, Math.ceil(font*span)+7)
    const extent = Math.max(r,tagWidth*.5)
    const left = x-extent-4, right = x+extent+4, top = y-r-4
    const bottom = y+r+4+(hub ? 0 : font+5)
    const available = n.depth > (hub ? .24 : .34) && left>0 && right<w && top>0 && bottom<h &&
      !boxes.some(b=>b.left<right && b.right>left && b.top<bottom && b.bottom>top)
    if (!available) {
      if (!el.hidden) el.hidden = true
      continue
    }
    n.label = true
    boxes.push({left,right,top,bottom})
    el.hidden = false
    el.style.visibility = 'visible'
    el.style.transform = 'translate3d('+x.toFixed(2)+'px,'+y.toFixed(2)+'px,0) translate(-50%,-50%)'
    el.style.setProperty('--size',(r*2).toFixed(1)+'px')
    el.style.fontSize = font+'px'
    el.style.zIndex = hub ? 3 : 2
    el.style.opacity = n.opacity
    el.style.setProperty('--max-label', tagWidth+'px')
  }
}

export function createPainter(canvas) {
  const ctx = canvas.getContext('2d')
  const view = {w:0,h:0,cx:0,cy:0,radius:0,zoom:1}
  const edgeControl = {}
  let pickable = []
  function resize(width,height) {
    const dpi = Math.min(2,window.devicePixelRatio || 1)
    canvas.width = Math.round(width*dpi)
    canvas.height = Math.round(height*dpi)
    ctx.setTransform(dpi,0,0,dpi,0,0)
    view.w=width; view.h=height; view.cx=width/2; view.cy=height/2
  }
  function draw(scene,rotation,zoom,dark,hot,buttons) {
    const {w,h} = view
    if (!w || !h) return
    view.radius = Math.max(10, Math.min(w-36,h-32)*.5*zoom)
    view.rotation = rotation
    view.zoom = zoom
    ctx.clearRect(0,0,w,h)
    ctx.globalAlpha = 1
    shell(ctx,view,dark)
    const neighbors = scene.linked.get(hot)
    for (const n of scene.nodes) {
      project(n.v,view,n)
      n.opacity = !neighbors || neighbors.has(n.id) ? 1 : .29
    }
    labels(scene,view,buttons)
    pickable = []
    for (const p of scene.tails) {
      project(p.v,view,p)
      const near = p.depth > 1/eye
      const color = groups[p.category]
      const alpha = (near ? .55 : .105) * p.a.opacity
      const size = clamp(view.radius/125,1.65,3.7)*p.scale
      ctx.globalAlpha = alpha * .64
      ctx.beginPath()
      ctx.moveTo(p.a.x,p.a.y)
      ctx.lineTo(p.x,p.y)
      ctx.strokeStyle = color
      ctx.lineWidth = .85
      ctx.stroke()
      disc(ctx,p,size,color,alpha)
      if (near) pickable.push(p)
    }
    for (const e of scene.edges) {
      const {a,b,kind,weight} = e
      const emphasis = hot && (a.id===hot || b.id===hot)
      const lit = MathUtils.smoothstep(Math.min(a.depth,b.depth)*.75+(a.depth+b.depth)*.125, -.12, .55)
      const category = kind !== 'related'
      const color = category || a.main || emphasis ? groups[a.main ? b.category : a.category] : (dark ? '#9ac6ff' : '#6f89b0')
      const opacity = a.main ? .72 : category ? .41 : .18
      ctx.globalAlpha = emphasis ? .92 : (neighbors ? .23 : 1) * (.026+(opacity-.026)*lit)
      ctx.strokeStyle=color
      ctx.lineWidth = emphasis ? 2.2 : (category ? .86 : .58) + Math.min(1.65,Math.sqrt(weight)*.16)
      if (kind==='mention') ctx.setLineDash([4,4])
      project(e.control,view,edgeControl)
      ctx.beginPath()
      ctx.moveTo(a.x,a.y)
      ctx.quadraticCurveTo(edgeControl.x,edgeControl.y,b.x,b.y)
      ctx.stroke()
      if (kind==='mention') ctx.setLineDash([])
    }
    for (const n of scene.nodes) {
      if (n.label) continue
      const near = n.depth > 1/eye
      const alpha = MathUtils.smoothstep(n.depth,-.25,.64)
      const radius = Math.min(n.r, near ? 7.5 : 4.5)
      disc(ctx,n,radius,groups[n.category],(.12 + .68*alpha)*n.opacity,near ? (dark ? '#183555' : '#fff') : null)
      if (near) pickable.push(n)
    }
    ctx.globalAlpha = 1
  }
  function pick(x,y) {
    let best, distance = Infinity
    for (const p of pickable) {
      const d = Math.hypot(x-p.x, y-p.y)
      if (d < (p.story ? 6 : 9) && d < distance) { best=p; distance=d }
    }
    return best
  }
  return {view, draw, resize, pick}
}
