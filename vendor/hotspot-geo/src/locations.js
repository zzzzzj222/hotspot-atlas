// The same live globe moves into the foreground of the active location drawer.
export const globeTarget = Symbol('hotspot globe target')

// Titles can mention more than one place. Prefer the most precise match within the selected branch.
export function lineage(place, places) {
  const trail = []
  while (place && !trail.some(p=>p.id===place.id)) {
    trail.unshift(place)
    place = place.parentId ? places.find(p=>p.id===place.parentId) : null
  }
  return trail
}

// Show cities first, then their districts. Counts come from the server so a story
// mentioning multiple districts still only counts once in the parent city.
export function provincePins(province,focus,places) {
  const cities=places.filter(p=>p.parentId===province.id && p.count>0)
  if (!cities.length) return [focus]
  const parents=new Set(cities.map(p=>p.id))
  const pins=cities.concat(places.filter(p=>parents.has(p.parentId) && p.count>0))
  if (focus.id!==province.id && !pins.some(p=>p.id===focus.id)) pins.push(focus)
  return pins
}

// A leader and a label overlap if they intersect on the x and y axes and
// the axis perpendicular to the leader. Leave a small gap around the text.
function crossesLabel(a,b,{x,y,half}) {
  const dx=b.x-a.x, dy=b.y-a.y, w=half+3, h=18
  return Math.abs(x-(a.x+b.x)/2)<=w+Math.abs(dx)/2
    && Math.abs(y-(a.y+b.y)/2)<=h+Math.abs(dy)/2
    && Math.abs(dx*(y-a.y)-dy*(x-a.x))<=w*Math.abs(dy)+h*Math.abs(dx)
}

const offsets=steps=>[0,...steps.flatMap(step=>[-step,step])]
const rows=offsets([17,34,51,68,85,102,119,136])

// Label offsets are independent of selection. Keep each anchor fixed at the true
// coordinate and try nearby positions before falling back to a dot on a dense map.
export function placeLabels(points,w,h) {
  const labels=[]
  const bottom=h-(h<400 ? 42 : 76)
  for (const point of points) {
    const half=point.size/2
    const side=half+16
    const columns=offsets([22,side,side+22,side+44,side+66,side+88,side+110])
    let label, best=Infinity
    for (const dy of rows) {
      if (Math.abs(dy)>=best) continue
      for (const dx of columns) {
        const x=Math.min(w-half-8,Math.max(half+8,point.x+dx))
        const y=point.y+dy
        if (y<20 || y>bottom-16) continue
        const length=Math.hypot(x-point.x,dy)
        if (length>=best) continue
        if (points.some(p=>Math.abs(x-p.x)<half+11 && Math.abs(y-p.y)<26)) continue
        if (labels.some(p=>Math.abs(x-p.x)<half+p.half+6 && Math.abs(y-p.y)<36)) continue
        const candidate={x,y,half}
        const crosses=labels.some(p=>crossesLabel(point,candidate,p) || crossesLabel(p.point,p,candidate))
        const score=length+(crosses?250:0)
        if (score<best) { label=candidate; best=score }
      }
    }
    if (label) labels.push({...label,point})
    point.label=label
  }
}

export function storyLocation(story, places, region) {
  const rank = { district:4, city:3, region:2, country:1 }
  const score = p => (rank[p.kind] || 0) + (region && lineage(p,places).some(a=>a.id===region.id) ? 10 : 0)
  return story?.locations?.reduce((best,p)=>!best || score(p)>score(best) ? p : best, null) ?? null
}
