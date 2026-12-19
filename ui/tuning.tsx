import { useLayoutEffect, useRef, useState } from "react"
import { Activity, AudioLines, Clock3, Mic, MonitorSmartphone, RotateCcw, SlidersHorizontal, Timer, Volume2, Wifi } from "lucide-react"
import { Badge } from "./components/ui/badge"
import { Button } from "./components/ui/button"
import { Input } from "./components/ui/input"
import { Item, ItemContent, ItemDescription } from "./components/ui/item"
import { Label } from "./components/ui/label"
import { Separator } from "./components/ui/separator"
import { Switch } from "./components/ui/switch"
import { AudioSlider } from "./controls"

// Mirror the shared player setting, including changes made by Restore defaults.
function AutoSync() {
  const input=useRef<HTMLInputElement>(null)
  const [enabled,setEnabled]=useState(true)
  useLayoutEffect(()=>{
    const el=input.current!
    const sync=()=>setEnabled(el.checked)
    el.addEventListener("sync-value",sync)
    return ()=>el.removeEventListener("sync-value",sync)
  },[])
  return <>
    <input hidden ref={input} type="checkbox" id="auto-sync" defaultChecked/>
    <Switch id="sync-switch" aria-describedby="sync-status" checked={enabled} onCheckedChange={value=>{
      input.current!.checked=value
      input.current!.dispatchEvent(new Event("change"))
      setEnabled(value)
    }}/>
  </>
}

const stats = [
  ["ping","网络往返",Wifi],["output","输出估算",Clock3],["drift","进度偏差",Activity]
] as const

export function Tuning() {
  return <>
    <div className="flex items-center gap-3">
      <Label htmlFor="name" className="shrink-0"><MonitorSmartphone className="size-4 text-muted-foreground"/>设备名称</Label>
      <Input id="name" maxLength={28} autoComplete="off" className="h-9 px-3"/>
    </div>
    <Item variant="muted" size="sm" className="grid grid-cols-3 gap-0 divide-x px-0 text-center tabular-nums">
      {stats.map(([key,label,Icon])=>
        <div key={key} className="grid justify-items-center gap-1">
          <span className="flex items-center gap-1 text-xs text-muted-foreground"><Icon className="size-3.5"/>{label}</span>
          <span id={key+"-stat"} className="text-base font-semibold leading-5"/>
        </div>)}
    </Item>
    <Item size="sm" className="sync-mode gap-2 border-border bg-muted/25">
      <ItemContent className="min-w-0 basis-full gap-1">
        <div className="flex items-center justify-between gap-2">
          <Label htmlFor="sync-switch" className="leading-snug"><AudioLines className="size-4 text-primary"/>自动调节出声时间</Label>
          <AutoSync/>
        </div>
        <ItemDescription id="sync-status" className="line-clamp-none text-xs"/>
      </ItemContent>
      <div id="automatic" hidden className="flex w-full items-center justify-between gap-2 border-t border-primary/15 pt-2">
        <p className="text-xs">用麦克风测量时差，每台约 4 秒</p>
        <Button size="sm" variant="outline" id="calibrate"><Mic/>声学校准</Button>
      </div>
    </Item>
    <div className="grid gap-2">
      <div className="flex items-center justify-between">
        <Label><SlidersHorizontal className="size-4 text-muted-foreground"/>出声时间微调</Label>
        <Badge variant="secondary" className="h-6 bg-primary/10 text-sm text-primary tabular-nums"><output id="delay-val"/></Badge>
      </div>
      <div className="flex items-center gap-3">
        <Button variant="outline" id="earlier" aria-label="提前 1 毫秒">−1</Button>
        <AudioSlider label="出声时间微调" id="delay" min={-250} max={250}/>
        <Button variant="outline" id="later" aria-label="延后 1 毫秒">+1</Button>
      </div>
      <p className="text-xs">本机先响就调正值，后响调负值。</p>
    </div>
    <div className="grid gap-1">
      <Label className="justify-between"><span className="flex items-center gap-2"><Volume2 className="size-4 text-muted-foreground"/>本机音量比例</span><output id="trim-val" className="tabular-nums"/></Label>
      <div className="flex px-1"><AudioSlider label="本机音量比例" id="trim"/></div>
    </div>
    <div id="jitter-box" className="grid gap-1">
      <Label className="justify-between"><span className="flex items-center gap-2"><Timer className="size-4"/>转播缓冲</span><output id="jitter-val"/></Label>
      <div className="flex px-1"><AudioSlider id="jitter" label="转播缓冲" min={20} max={260} step={5} initial={55}/></div>
      <p className="text-xs">仅用于实时转播，卡顿时可增大缓冲。</p>
    </div>
    <Separator/>
    <div className="flex items-center gap-3">
      <Button size="lg" variant="ghost" id="reset"><RotateCcw/>恢复默认</Button>
      <Button size="lg" className="flex-1" id="tick"><Activity/>播放校准音</Button>
    </div>
  </>
}
