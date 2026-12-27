// Natural Earth Admin 0/1 (public domain). Project only the active area onto a local
// orthographic patch, so a small province gets the same texture resolution as a country.
const rad=Math.PI/180
const size=1024

export function resolveOutline(place, places, regions) {
  if (!place || !regions) return null
  const byId=new Map(places.map(p=>[p.id,p]))
  const visited=new Set()
  for (let p=place;p && !visited.has(p.id);p=byId.get(p.parentId)) {
    visited.add(p.id)
    if (Object.hasOwn(regions,p.id)) return p
    if (Object.hasOwn(regions,p.parentId)) return byId.get(p.parentId) || {...place,id:p.parentId}
  }
  return null
}

export function makePatch(area, regions) {
  if (!area) return null
  const rings=regions[area.id]
  // Keep this frame stable while switching between hotspots inside the same province.
  const lat=area.lat*rad, lon=area.lon*rad
  const s=Math.sin(lat), c=Math.cos(lat)
  function project(longitude,latitude) {
    const a=latitude*rad, b=longitude*rad-lon, z=Math.cos(a)*Math.cos(b)
    return [Math.cos(a)*Math.sin(b),s*z-c*Math.sin(a),c*z+s*Math.sin(a)]
  }
  const paths=rings.map(ring=>ring.map(([x,y])=>project(x,y)))
  const bounds={left:0,top:0,right:0,bottom:0}
  let reach=.001
  for (const [x,y,z] of paths.flat()) {
    // Distant overseas islands should not shrink the mainland into a speck.
    if (z<=.55) continue
    reach=Math.max(reach,Math.hypot(x,y))
    // At the end of the flight the visible hemisphere is projected on its tangent plane.
    bounds.left=Math.min(bounds.left,x/z)
    bounds.right=Math.max(bounds.right,x/z)
    bounds.top=Math.min(bounds.top,y/z)
    bounds.bottom=Math.max(bounds.bottom,y/z)
  }
  const zoom=.9/reach
  const path=new Path2D(), projected=new Path2D()
  for (const ring of paths) {
    if (ring.some(([,,z])=>z<=0)) continue
    for (const [i,[x,y,z]] of ring.entries()) {
      const px=size*(.5+x*zoom*.5), py=size*(.5+y*zoom*.5)
      const op=i===0?'moveTo':'lineTo'
      path[op](px,py)
      projected[op](x/z,y/z)
    }
    path.closePath()
    projected.closePath()
  }
  const mask=document.createElement('canvas')
  mask.width=mask.height=size
  const g=mask.getContext('2d')
  g.fillStyle='#000'
  g.fillRect(0,0,size,size)
  // Independent channels encode the interior, luminous rim and diffuse halo.
  g.globalCompositeOperation='lighter'
  g.fillStyle='#f00'
  g.fill(path,'evenodd')
  g.lineJoin='round'
  if (area.id==='cn' || area.id.startsWith('cn-')) {
    // Subtle nearby boundaries give the selected province context, including along the coast.
    const neighbors=new Path2D()
    for (const [id,shapes] of Object.entries(regions)) {
      if (!id.startsWith('cn-') || id===area.id) continue
      for (const ring of shapes) {
        for (const [i,[a,b]] of ring.entries()) {
          const [x,y]=project(a,b)
          const px=size*(.5+x*zoom*.5), py=size*(.5+y*zoom*.5)
          if (i===0) neighbors.moveTo(px,py)
          else neighbors.lineTo(px,py)
        }
        neighbors.closePath()
      }
    }
    g.lineWidth=1.75
    g.strokeStyle='#004000'
    g.stroke(neighbors)
  }
  g.lineWidth=4
  g.shadowColor='#00f'
  g.shadowBlur=15
  g.strokeStyle='#0f0'
  g.stroke(path)
  return {
    id:area.id, name:area.name, mask, projected, bounds, zoom, lat, lon,
    east:[Math.cos(lon),0,-Math.sin(lon)],
    north:[-s*Math.sin(lon),c,-s*Math.cos(lon)],
    front:[c*Math.sin(lon),s,c*Math.cos(lon)]
  }
}

// Keep the outline inside the usable rectangle, independent of how wide the globe view is.
// The same pixel-space camera drives the shader, clickable pins and non-WebGL fallback.
export function focusFrame(place,area,w,h) {
  const top=Math.min(86,Math.max(42,h*.1))
  const bottom=h<400?40:Math.min(128,Math.max(82,h*.13))
  const {left,right,top:north,bottom:south}=area?.bounds ?? {left:-.4,right:.4,top:-.4,bottom:.4}
  const radius=Math.min(w*.84/Math.max(.001,right-left),Math.max(1,h-top-bottom)/Math.max(.001,south-north))
  return {
    pitch:area?.lat ?? place.lat*rad,
    yaw:-(area?.lon ?? place.lon*rad),
    x:(w-radius*(left+right))*.5,
    y:(h+top-bottom-radius*(north+south))*.5,
    radius, focus:1
  }
}
