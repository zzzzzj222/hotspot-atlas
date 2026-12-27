import outline from './land.js'

// The same land mask drives the 3D shader and a low-cost orthographic fallback.
export function renderAtlas() {
  const map = document.createElement('canvas')
  map.width = 1800
  map.height = 900
  const ctx = map.getContext('2d', { willReadFrequently: true })
  ctx.setTransform(.5, 0, 0, -.5, 900, 450)
  ctx.fillStyle = '#fff'
  ctx.fill(new Path2D(outline), 'evenodd')
  const pixels = ctx.getImageData(0, 0, 1800, 900).data
  const poster = document.createElement('canvas')
  poster.width = poster.height = 640
  const draw = poster.getContext('2d')
  draw.translate(320,320)
  const gradient = draw.createRadialGradient(0,0,0,0,0,304)
  gradient.addColorStop(0,'#062759')
  gradient.addColorStop(.87,'#0c4384')
  gradient.addColorStop(.98,'#339cff')
  gradient.addColorStop(1,'#8ae9ff')
  draw.fillStyle = gradient
  draw.shadowColor = '#26a8ff'
  draw.shadowBlur = 28
  draw.beginPath()
  draw.arc(0,0,303,0,Math.PI*2)
  draw.fill()
  draw.shadowBlur = 0
  const rad = Math.PI/180
  for(let lat=-88;lat<90;lat+=1.5) {
    const c=Math.cos(lat*rad)
    for(let lon=-180;lon<180;lon+=1.6/c) {
      const z=c*Math.cos((lon-104)*rad), y=Math.sin(lat*rad)
      if (.88*z+.48*y<0) continue
      const i=Math.floor((90-lat)*5)*1800+Math.floor((lon+180)*5)
      draw.fillStyle = pixels[4*i+3]>120?'#89ebff':'#1957a3'
      draw.beginPath()
      draw.arc(302*c*Math.sin((lon-104)*rad),302*(.48*z-.88*y),2.2,0,Math.PI*2)
      draw.fill()
    }
  }
  draw.strokeStyle = '#62e4ff'
  for(const a of [-.38,.13]) {
    draw.beginPath()
    draw.ellipse(0,0,393,94,a,0,Math.PI*2)
    draw.stroke()
  }
  return {map,poster:poster.toDataURL()}
}

// Keep the same full-bleed framing and marker positions when WebGL is unavailable.
export function focusPoster(area,view,w,h) {
  const canvas=document.createElement('canvas')
  const ratio=Math.min(1.5,devicePixelRatio,2048/Math.max(w,h))
  canvas.width=Math.round(w*ratio)
  canvas.height=Math.round(h*ratio)
  const ctx=canvas.getContext('2d')
  ctx.scale(ratio,ratio)
  const ocean=ctx.createLinearGradient(0,0,w,h)
  ocean.addColorStop(0,'#185594')
  ocean.addColorStop(1,'#051832')
  ctx.fillStyle=ocean
  ctx.fillRect(0,0,w,h)
  ctx.fillStyle='#4681af'
  for(let x=0;x<w;x+=8) for(let y=0;y<h;y+=8) ctx.fillRect(x,y,1.6,1.6)
  if (area) {
    ctx.translate(view.x,view.y)
    ctx.scale(view.radius,view.radius)
    ctx.fillStyle='#087f9e'
    ctx.fill(area.projected,'evenodd')
    ctx.strokeStyle='#ffe18a'
    ctx.shadowColor='#ffa023'
    ctx.shadowBlur=10
    ctx.lineWidth=3/view.radius
    ctx.lineJoin='round'
    ctx.stroke(area.projected)
  }
  return canvas.toDataURL()
}
