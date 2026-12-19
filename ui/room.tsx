import { useLayoutEffect,useState,useRef } from "react"
import { Button } from "./components/ui/button"
import { Badge } from "./components/ui/badge"
import { Card, CardHeader, CardTitle, CardAction, CardDescription, CardContent, CardFooter } from "./components/ui/card"
import { Item, ItemContent, ItemDescription, ItemTitle, ItemMedia, ItemActions, ItemGroup } from "./components/ui/item"
import { Label } from "./components/ui/label"
import { AudioSlider, PlaybackIcon, UploadProgress } from "./controls"
import { Activity,AudioLines,Cast,ChevronDown,ChevronRight,ExternalLink,Headphones,Link2,ListMusic,Monitor,
  Plus,Radio,SkipBack,SkipForward,SlidersHorizontal,Smartphone,QrCode,Volume2,VolumeX,X } from "lucide-react"

const click=(id:string)=>document.getElementById(id)?.click()

import { Bar,BarChart,CartesianGrid,YAxis } from "recharts"
import { ChartContainer,ChartTooltip,ChartTooltipContent } from "./components/ui/chart"

export function RoomHistory() {
  const chart=useRef<HTMLDivElement>(null)
  const [count,setCount]=useState(15)
  const [samples,setSamples]=useState<number[]>([])
  useLayoutEffect(()=>{
    const observer=new ResizeObserver(([{contentRect:{width}}])=>{
      if(width) setCount(Math.min(30,Math.max(15,Math.floor((width-32)/16))))
    })
    observer.observe(chart.current!)
    const update=(e:CustomEvent<number[]>)=>setSamples(e.detail)
    document.addEventListener("room-probes",update)
    return ()=>{
      observer.disconnect()
      document.removeEventListener("room-probes",update)
    }
  },[])
  const visible=samples.slice(-count)
  const data=Array.from({length:count},(_,i)=>({delay:visible[i+visible.length-count] ?? null}))
  return <Card id="history" className="min-w-0">
    <CardHeader>
      <CardTitle>网络往返</CardTitle>
      <CardDescription>最近 {visible.length} 次 · 毫秒</CardDescription>
      <CardAction><Badge variant="outline" id="stat-clock"/></CardAction>
    </CardHeader>
    <CardContent className="min-h-20 flex-1">
      <div ref={chart} className="h-full" data-capacity={count}>
        <ChartContainer className="size-full aspect-auto" config={{delay:{label:"往返 (ms)",color:"var(--color-chart-1)"}}}>
          <BarChart data={data} barCategoryGap="19%" aria-label="网络往返时间（毫秒）">
            <CartesianGrid vertical={false}/>
            <YAxis width={32} tickLine={false} axisLine={false} tickCount={4} domain={[0,(max:number)=>Math.max(1,Math.ceil(max))]}/>
            <ChartTooltip content={<ChartTooltipContent hideLabel/>}/>
            <Bar dataKey="delay" fill="var(--color-delay)" radius={[4,4,0,0]} maxBarSize={16} minPointSize={2} isAnimationActive={false}/>
          </BarChart>
        </ChartContainer>
      </div>
    </CardContent>
    <CardContent>
      <div className="grid w-full grid-cols-2 gap-3">
        {[["在线设备","devices","ready"],["队列歌曲","songs","mode"]].map(([label,key,detail])=>
          <Item key={key} variant="muted" className="flex-col items-stretch">
            <ItemContent className="gap-1">
              <ItemDescription className="text-xs font-medium tracking-wider text-muted-foreground uppercase">{label}</ItemDescription>
              <span className="text-base font-semibold" id={"stat-"+key}/>
              <span className="text-sm text-muted-foreground" id={"stat-"+detail}/>
            </ItemContent>
          </Item>)}
      </div>
    </CardContent>
    <CardFooter className="mt-auto"><Button className="w-full" onClick={()=>click("adjust")}>调校本机</Button></CardFooter>
  </Card>
}

export function PlayerCard() {
  return <Card id="player" className="player min-w-0 scroll-mt-4" aria-label="播放器">
    <CardHeader className="items-center">
      <CardTitle className="flex items-center gap-2"><AudioLines className="size-5"/><span id="playing-status"/></CardTitle>
      <CardAction><Button variant="outline" id="source"><Radio/><span id="source-label">音源</span><ChevronDown/></Button></CardAction>
    </CardHeader>
    <CardContent className="flex flex-1 flex-col items-center justify-center gap-4">
      <div className="vinyl" aria-hidden="true">
        <div className="record"/>
        <div className="@container relative size-(--cover) overflow-hidden rounded-xl shadow-xl">
          <canvas width="720" height="720" className="size-full" id="cover"/>
          <span className="absolute top-[8%] left-[8%] hidden @[96px]:flex items-center gap-1 text-[8px] font-semibold tracking-widest"><AudioLines className="size-3"/>SYNCWAVE</span>
          <span id="art-no" className="absolute right-[8%] bottom-[6%] hidden @[96px]:block text-xs"/>
        </div>
      </div>
      <div className="title w-full min-w-0 text-center">
        <h1 className="truncate text-2xl font-semibold" id="track-title" dir="auto"/>
        <CardDescription className="mt-1 truncate" id="track-detail"/>
      </div>
      <div className="w-full max-w-md space-y-2">
        <div id="timeline">
          <div className="flex px-2"><AudioSlider id="seek" label="播放进度" max={32000} step={10}/></div>
          <div className="flex justify-between text-xs text-muted-foreground tabular-nums"><span id="elapsed"/><span id="duration"/></div>
        </div>
        <Item id="live-meter" variant="muted" hidden><Radio/><span id="live-status"/></Item>
        <div id="live-buttons" hidden className="flex items-center justify-center gap-3">
          <Button variant="ghost" size="icon-lg" id="media-prev" aria-label="音源上一首"><SkipBack/></Button>
          <Button variant="secondary" id="media-toggle">播放 / 暂停</Button>
          <Button variant="ghost" size="icon-lg" id="media-next" aria-label="音源下一首"><SkipForward/></Button>
        </div>
        <div id="transport" className="mx-auto flex max-w-xs items-center justify-between">
          <Button variant="ghost" size="icon-lg" id="repeat"><PlaybackIcon name="repeat"/></Button>
          <Button variant="ghost" size="icon-lg" id="prev" aria-label="上一首"><SkipBack className="size-5"/></Button>
          <Button size="icon-lg" className="size-13 rounded-full" id="play"><PlaybackIcon name="play" large/></Button>
          <Button variant="ghost" size="icon-lg" id="next" aria-label="下一首"><SkipForward className="size-5"/></Button>
          <Button variant="ghost" size="icon-lg" id="show-queue" aria-label="播放队列"><ListMusic/></Button>
        </div>
        <div className="flex items-center gap-3 text-muted-foreground">
          <Button variant="ghost" size="icon" id="mute"><PlaybackIcon name="volume"/></Button>
          <Label htmlFor="level" className="shrink-0 text-xs">同步音量</Label>
          <AudioSlider id="level" label="同步音量" initial={58}/>
          <output id="percent" htmlFor="level" className="w-10 text-right text-xs tabular-nums"/>
        </div>
        <Button id="unlock-again" hidden className="w-full">点按恢复声音</Button>
        <Button id="retry" hidden className="w-full">重新加载歌曲</Button>
      </div>
    </CardContent>
  </Card>
}

export function Compact() {
  return <nav id="compact" aria-label="迷你播放器" hidden className="fixed inset-x-3 bottom-3 z-10 md:hidden">
    <Card size="sm"><CardContent className="flex items-center gap-1">
      <Button id="go-player" variant="ghost" className="min-w-0 flex-1 justify-start px-0" aria-label="回到播放器">
        <canvas id="mini-art" width="120" height="120" className="size-9 rounded-lg grayscale"/>
        <span className="min-w-0 text-left"><span className="block truncate" id="mini-title"/><span className="block text-xs text-muted-foreground" id="mini-status"/></span>
      </Button>
      <Button variant="ghost" size="icon" id="mini-play"><PlaybackIcon name="play"/></Button>
      <Button variant="ghost" size="icon" id="mini-share" aria-label="分享点歌"><Link2/></Button>
      <Button variant="ghost" size="icon" id="mini-adjust" aria-label="调校本机"><SlidersHorizontal/></Button>
    </CardContent></Card>
  </nav>
}

function Shortcut({id,icon,title,detail}) {
  return <Item variant="muted" size="sm" asChild>
    <button id={id} className="text-left">
      <ItemMedia>{icon}</ItemMedia><ItemContent><ItemTitle>{title}</ItemTitle><ItemDescription>{detail}</ItemDescription></ItemContent>
      <ItemActions><ChevronRight className="size-4"/></ItemActions>
    </button>
  </Item>
}

export function Library() {
  return <Card id="library" className="min-w-0">
    <CardHeader>
      <CardTitle className="flex items-center gap-2">播放队列<Badge id="queue-count" variant="secondary"/></CardTitle>
      <CardAction><span id="queue-hint" hidden/><Button id="demo" size="sm" variant="ghost"><Headphones/>试听</Button></CardAction>
    </CardHeader>
    <CardContent className="space-y-3">
      <div className="grid grid-cols-2 gap-2">
        <Button id="share"><Link2/>分享点歌</Button>
        <Button id="add" variant="outline"><Plus/>添加歌曲</Button>
        <input type="file" id="files" accept="audio/*,.mp3,.wav,.flac,.aac,.m4a,.ogg,.aiff" multiple hidden/>
      </div>
      <Button id="music-open" hidden variant="secondary" className="w-full"><ListMusic/>添加歌单 · 网易云 / 汽水</Button>
      <UploadProgress/>
      <Item id="request" variant="muted" hidden className="flex-col items-stretch">
        <div className="flex items-center justify-between"><Badge id="request-provider"/><Button variant="ghost" size="icon" id="dismiss" aria-label="收起点歌请求"><X/></Button></div>
        <ItemContent><ItemTitle id="request-title" className="break-all"/><ItemDescription id="request-info" className="line-clamp-none"/></ItemContent>
        <ItemActions className="flex-wrap">
          <Button variant="outline" id="relay">实时转播</Button>
          <Button variant="outline" id="music-request" hidden>解析点歌</Button>
          <Button id="open-link">打开原 App<ExternalLink/></Button>
        </ItemActions>
      </Item>
      <div id="songs" className="space-y-2 empty:hidden"/>
      <ItemGroup id="empty">
        <Shortcut id="quick-demo" title="潮汐序曲" detail="原创试听 · 32 秒" icon={<canvas width="120" height="120" id="sample-art" className="size-9 rounded-lg grayscale"/>}/>
        <Shortcut id="quick-cast" title="从音乐 App 投放" detail="查看 DLNA 与实时转播" icon={<Cast className="mx-2 size-5"/>}/>
      </ItemGroup>
    </CardContent>
  </Card>
}

export function Devices() {
  return <Card id="devices" className="min-w-0">
    <CardHeader>
      <CardTitle className="flex items-center gap-2">播放设备<Badge variant="secondary" id="device-count"/></CardTitle>
      <CardAction><Button id="adjust" size="sm" variant="ghost"><SlidersHorizontal/>调校</Button></CardAction>
    </CardHeader>
    <CardContent className="space-y-3">
      <div id="members" className="space-y-2"/>
      <Button id="pair-phone" variant="outline" className="w-full"><QrCode/>扫码添加另一台设备</Button>
      <Shortcut id="quick-check" title="检查设备同步" detail="播放校准音，微调本机出声时间" icon={<Activity className="size-5"/>}/>
    </CardContent>
  </Card>
}

export function MemberRows({rows,handlers}) {
  return rows.map(({device,id,local,pc,name,extra,status,playback,canToggle})=>
    <Item key={id} size="sm" className={"member flex-nowrap "+(local?"self ":"")+(playback?"":"opacity-70")} variant="muted">
      <ItemMedia>{pc?<Monitor className="size-5"/>:<Smartphone className="size-5"/>}</ItemMedia>
      <ItemContent className="min-w-0"><ItemTitle className="block max-w-full truncate">{name}</ItemTitle><ItemDescription>{extra}</ItemDescription></ItemContent>
      <Badge variant={playback?"outline":"secondary"} className="tag shrink-0">{status}</Badge>
      {canToggle && <Button
        variant={playback?"ghost":"secondary"}
        size="icon-sm"
        className="shrink-0 text-muted-foreground hover:text-foreground"
        aria-pressed={playback}
        aria-label={(playback?"关闭 ":"开启 ")+name+" 播放"}
        title={playback?"设为不播放":"恢复该设备播放"}
        onClick={()=>handlers.togglePlayback(device)}>
        {playback?<Volume2 className="size-4"/>:<VolumeX className="size-4"/>}
      </Button>}
    </Item>)
}

export function SongRows({rows,handlers,live}) {
  return rows.map(({track,number,selected,name,extra})=>
    <Item key={track.id} aria-current={selected} variant={selected?"muted":"default"} size="xs" className="song flex-nowrap">
      <Button disabled={live} variant="ghost" className="h-auto min-w-0 flex-1 justify-start text-left" title={track.name} onClick={()=>handlers.select(track.id)}>
        {selected?<AudioLines/>:number}
        <span className="min-w-0"><span className="block truncate">{name}</span><span className="block text-xs text-muted-foreground">{extra}</span></span>
      </Button>
      <Button variant="ghost" size="icon" aria-label={"移除 "+track.name} onClick={()=>handlers.remove(track)}><X/></Button>
    </Item>)
}
