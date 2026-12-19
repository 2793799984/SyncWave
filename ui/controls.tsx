import { useLayoutEffect, useRef, useState } from "react"
import { Slider } from "./components/ui/slider"
import { Progress } from "./components/ui/progress"
import { Tabs, TabsList, TabsTrigger } from "./components/ui/tabs"
import { Play, Pause, LoaderCircle, Repeat, Repeat1, ListEnd, Volume2, VolumeX, Headphones } from "lucide-react"

// The audio engine shares the same numeric input/change contract with iOS.
export function AudioSlider({id, label, min=0, max=100, step=1, initial=0}) {
  const input = useRef<HTMLInputElement>(null)
  const [value,setValue] = useState(initial)
  const [limit,setLimit] = useState(max)
  const [disabled,setDisabled] = useState(false)
  useLayoutEffect(() => {
    const node = input.current!
    const sync = () => {
      setValue(node.valueAsNumber)
      setLimit(+node.max)
      setDisabled(node.disabled)
    }
    const observer = new MutationObserver(sync)
    observer.observe(node,{attributes:true,attributeFilter:["disabled","max"]})
    node.addEventListener("sync-value",sync)
    return () => { observer.disconnect(); node.removeEventListener("sync-value",sync) }
  },[])
  function notify(n:number, event:string) {
    const node = input.current!
    node.value = String(n)
    setValue(node.valueAsNumber)
    node.dispatchEvent(new Event(event))
  }
  return <>
    <input ref={input} hidden id={id} type="range" min={min} max={max} step={step} defaultValue={initial}/>
    <Slider className="h-8 min-w-0 flex-1" min={min} max={limit} step={step}
      thumbLabel={label} disabled={disabled} value={[value]}
      onValueChange={([n])=>notify(n,"input")} onValueCommit={([n])=>notify(n,"change")}
      onPointerCancel={()=>input.current!.dispatchEvent(new Event("pointercancel"))}/>
  </>
}

export function UploadProgress() {
  const [value,set] = useState(0)
  useLayoutEffect(()=>{
    const node = document.getElementById("progress")!
    const observer = new MutationObserver(()=>set((node as HTMLProgressElement).value))
    observer.observe(node,{attributes:true,attributeFilter:["value"]})
    return ()=>observer.disconnect()
  },[])
  return <div id="upload" hidden className="space-y-2">
    <progress hidden id="progress" max="100"/><Progress value={value}/><span id="upload-label"/>
  </div>
}

export function Choices({id,items}:{id?:string,items:[string,React.ReactNode][]}) {
  const [value,set] = useState(items[0][0])
  const pointer = useRef(false)
  useLayoutEffect(()=>{
    const observer=new MutationObserver(()=>{
      const active=items.find(([key])=>document.getElementById(key)?.getAttribute("aria-pressed")==="true")
      if(active) set(active[0])
    })
    items.forEach(([key])=>observer.observe(document.getElementById(key)!,{attributes:true,attributeFilter:["aria-pressed"]}))
    return ()=>observer.disconnect()
  },[items])
  return <Tabs id={id} value={value} onValueChange={key=>{
    set(key)
    if(!pointer.current) document.getElementById(key)?.click()
  }}>
    <TabsList className="w-full" onPointerDown={()=>{pointer.current=true}} onClick={()=>{pointer.current=false}}>{items.map(([key,label])=>
      <TabsTrigger key={key} id={key} value={key}>{label}</TabsTrigger>)}</TabsList>
  </Tabs>
}

const icons={play:Play,pause:Pause,loading:LoaderCircle,repeat:Repeat,one:Repeat1,stop:ListEnd,volume:Volume2,muted:VolumeX,headphones:Headphones}
export function PlaybackIcon({name,large=false}) {
  const [current,set] = useState(name)
  const ref=useRef<HTMLSpanElement>(null)
  useLayoutEffect(()=>{
    const node=ref.current!
    const update=(e:CustomEvent)=>set(e.detail)
    node.addEventListener("playback-icon",update)
    return ()=>node.removeEventListener("playback-icon",update)
  },[])
  const Icon=icons[current] ?? Play
  return <span ref={ref} data-playback-icon><Icon className={(large?"size-6":"size-4")+(current==="loading"?" animate-spin":"")}/></span>
}
