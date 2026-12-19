import { useEffect,useState } from "react"
import { createRoot } from "react-dom/client"
import { flushSync } from "react-dom"
import { AudioLines, CircleHelp, FileMusic, ChartColumn, Maximize, Minimize, RotateCw, Hash, ArrowRight,
  ListMusic, Settings, QrCode, Volume2, Focus, LayoutDashboard } from "lucide-react"
import { Tabs, TabsList, TabsTrigger } from "./components/ui/tabs"
import { toast } from "sonner"
import { Toaster } from "./components/ui/sonner"
import { SidebarProvider, Sidebar, SidebarInset, SidebarHeader, SidebarContent, SidebarFooter,
  SidebarMenu, SidebarMenuItem, SidebarMenuButton, SidebarGroup, SidebarGroupLabel,
  SidebarTrigger, useSidebar } from "./components/ui/sidebar"
import { Button } from "./components/ui/button"
import { Input } from "./components/ui/input"
import { Separator } from "./components/ui/separator"
import { Card,CardHeader,CardTitle,CardDescription,CardContent } from "./components/ui/card"
import { Compact,Devices,Library,MemberRows,PlayerCard,RoomHistory,SongRows } from "./room"
import { RoomArt } from "./room-art"
import { initTheme } from "./appearance"
import { mountSettings } from "./settings"

const panels = {player:"播放", history:"网络", library:"队列", devices:"设备"}
let queue:string[] = []
let probes:{time:number,delay:number}[] = []

function download(file:string, lines:string[]) {
  const link=document.createElement("a")
  link.href=URL.createObjectURL(new Blob(["\ufeff",lines.join("\r\n")],{type:"text/plain;charset=utf-8"}))
  link.download=file
  link.click()
  setTimeout(()=>URL.revokeObjectURL(link.href),10000)
}

function Navigation({focus,toggle}:{focus:boolean,toggle:()=>void}) {
  const [owner,setOwner]=useState(false)
  useEffect(()=>{
    const update=()=>setOwner(!document.getElementById("music-open")!.hidden)
    update()
    document.addEventListener("room-access",update)
    return ()=>document.removeEventListener("room-access",update)
  },[])
  const [full,setFull]=useState(!!document.fullscreenElement)
  useEffect(()=>{
    const sync=()=>setFull(!!document.fullscreenElement)
    document.addEventListener("fullscreenchange",sync)
    return ()=>document.removeEventListener("fullscreenchange",sync)
  },[])
  const { setOpenMobile, openMobile } = useSidebar()
  useEffect(() => {
    if (!openMobile) return
    const close = () => setOpenMobile(false)
    window.addEventListener("syncwave:close-navigation", close)
    return () => window.removeEventListener("syncwave:close-navigation", close)
  }, [openMobile, setOpenMobile])
  const action = (label:string, Icon:typeof Focus, run:()=>void) =>
    <SidebarMenuItem>
      <SidebarMenuButton onClick={()=>{
        if(openMobile) flushSync(()=>setOpenMobile(false))
        run()
      }}><Icon/><span>{label}</span></SidebarMenuButton>
    </SidebarMenuItem>
  return <Sidebar variant="inset">
    <SidebarHeader>
      <div className="flex items-center gap-2 px-3 py-2 text-lg font-semibold tracking-tight"><AudioLines className="size-4"/>SyncWave</div>
    </SidebarHeader>
    <SidebarContent>
      {owner && <SidebarGroup>
        <SidebarGroupLabel>在线音乐</SidebarGroupLabel>
        <SidebarMenu>{action("添加歌单",ListMusic,()=>document.getElementById("music-open")?.click())}</SidebarMenu>
      </SidebarGroup>}
      <SidebarGroup>
        <SidebarGroupLabel>显示</SidebarGroupLabel>
        <SidebarMenu>
          {action(focus?"返回概览":"专注播放",focus?LayoutDashboard:Focus,toggle)}
          {document.fullscreenEnabled && action(full?"退出全屏":"全屏显示",full?Minimize:Maximize,async()=>{
            try {
              if(document.fullscreenElement) await document.exitFullscreen()
              else await document.documentElement.requestFullscreen()
            } catch { toast("当前窗口无法切换全屏") }
          })}
        </SidebarMenu>
      </SidebarGroup>
      <SidebarGroup>
        <SidebarGroupLabel>导出</SidebarGroupLabel>
        <SidebarMenu>
          {action("保存歌单",FileMusic,()=>queue.length ? download("SyncWave-歌单.txt",queue) : toast("播放队列为空"))}
          {action("导出网络记录",ChartColumn,()=>{
            if(!probes.length) return toast("等待网络测量")
            download("SyncWave-网络.csv",["时间 (UTC),往返时间 (ms)",...probes.map(s=>
              new Date(performance.timeOrigin+s.time).toISOString()+","+s.delay.toFixed(2))])
          })}
        </SidebarMenu>
      </SidebarGroup>
    </SidebarContent>
    <SidebarFooter><SidebarMenu>
      {action("使用帮助",CircleHelp,()=>document.getElementById("help")?.click())}
      {action("设置",Settings,()=>document.dispatchEvent(new Event("open-settings")))}
    </SidebarMenu></SidebarFooter>
  </Sidebar>
}

function JoinRoom() {
  return <Card className="text-center">
    <CardHeader>
      <RoomArt/>
      <CardTitle id="gate-title" role="status" className="text-xl">正在连接房间</CardTitle>
      <CardDescription id="gate-text">请确保设备在同一个 Wi-Fi 下</CardDescription>
      <p id="pin-error" role="alert" className="text-destructive empty:hidden"/>
    </CardHeader>
    <CardContent className="grid gap-3">
      <form id="pair" className="grid gap-3" hidden noValidate>
        <Input id="pin" type="text" inputMode="numeric" autoComplete="one-time-code" maxLength={6}
          pattern="[0-9]{6}" placeholder="输入 6 位房间码" aria-label="六位房间码" aria-describedby="pin-error" required className="text-center tabular-nums"/>
        <Button size="lg" type="submit"><span id="pair-label">加入房间</span><ArrowRight/></Button>
      </form>
      <Button id="enter" size="lg" hidden><Volume2/>加入并开启声音</Button>
      <Button id="recover" hidden><RotateCw/>重新连接</Button>
      <Button id="re-pair" variant="ghost" hidden><Hash/>使用房间码配对</Button>
    </CardContent>
  </Card>
}

function Room() {
  const [panel,setPanel]=useState("player")
  const [focus,setFocus]=useState(false)
  useEffect(()=>{
    const select=(event:CustomEvent<string>)=>{
      setFocus(false)
      setPanel(event.detail)
    }
    document.addEventListener("room-panel",select)
    return ()=>document.removeEventListener("room-panel",select)
  },[])
  return <SidebarProvider className="h-dvh min-h-0" style={{"--sidebar-width":"clamp(192px,18vw,264px)"} as React.CSSProperties}>
    <Navigation focus={focus} toggle={()=>{setPanel("player");setFocus(!focus)}}/>
    <SidebarInset id="main" data-focus={focus} data-panel={panel} className="min-w-0">
      <header className="flex h-16 shrink-0 items-center gap-2 border-b px-3 sm:px-6">
        <SidebarTrigger aria-label="切换侧栏" className="-ml-1"/>
        <Separator orientation="vertical" className="mx-1 data-vertical:self-center data-vertical:h-4"/>
        <h1 className="hidden text-base font-medium md:block">{focus?"专注播放":"房间概览"}</h1>
        <strong className="font-semibold tracking-tight md:hidden">SyncWave</strong>
        {focus && <Button variant="outline" size="sm" onClick={()=>setFocus(false)}>返回概览</Button>}
        <Button id="network" variant="ghost" size="sm" className="group ml-auto gap-2 text-xs sm:text-sm">
          <span className="size-1.5 rounded-full bg-emerald-300 group-[.offline]:bg-amber-400"/><span id="online"/>
        </Button>
        <Button id="invite" aria-label="邀请设备"><QrCode/><span className="hidden sm:inline">邀请设备</span></Button>
      </header>
      <Tabs className="panel-tabs shrink-0 px-3 pt-2" value={panel} onValueChange={setPanel}>
        <TabsList className="w-full" aria-label="房间面板">
          {Object.entries(panels).map(([id,label])=>
            <TabsTrigger key={id} value={id} aria-controls={id}>{label}</TabsTrigger>)}
        </TabsList>
      </Tabs>
      <div className="room-grid mx-auto grid w-full max-w-[1440px] min-h-0 flex-1">
        <PlayerCard/><RoomHistory/><Library/><Devices/>
      </div>
      <footer id="footer" className="flex items-center justify-between px-5 pb-2 text-xs text-muted-foreground">
        <span id="foot-status"/>
        <Button id="help" variant="ghost" size="sm" className="md:hidden"><CircleHelp/>使用帮助</Button>
      </footer>
      <Compact/>
    </SidebarInset>
  </SidebarProvider>
}

export function mount() {
  initTheme()
  const app=document.getElementById("app")!
  app.hidden=true
  const gate=document.getElementById("gate")!
  gate.className="grid min-h-dvh place-items-center p-4"
  const messages=document.getElementById("toast")!
  messages.hidden=false
  flushSync(()=>{
    createRoot(gate).render(<JoinRoom/>)
    createRoot(app).render(<Room/>)
    createRoot(messages).render(<Toaster/>)
  })
  const dialogs=mountSettings()
  const members=createRoot(document.getElementById("members")!)
  const songs=createRoot(document.getElementById("songs")!)
  let newest:typeof probes[number] | undefined
  return {
    ...dialogs, toast,
    members(rows,handlers){members.render(<MemberRows rows={rows} handlers={handlers}/>)},
    songs(rows,handlers,live){queue=rows.map(row=>row.name);songs.render(<SongRows rows={rows} handlers={handlers} live={live}/>)},
    probes(samples){
      if(newest===samples.at(-1)) return
      // Keep display history across the clock filter’s rolling 30-second window.
      const last=samples.indexOf(newest)
      probes=last<0 ? samples.slice(-30) : probes.concat(samples.slice(last+1)).slice(-30)
      newest=samples.at(-1)
      document.dispatchEvent(new CustomEvent("room-probes",{detail:probes.map(s=>s.delay)}))
    }
  }
}
