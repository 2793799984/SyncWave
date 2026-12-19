import { useState, useSyncExternalStore } from "react"
import { Monitor, Moon, Play, RotateCcw, Sun } from "lucide-react"
import { applyPalette, defaultPalette, PaletteEditor, readPalette } from "./palette"
import { Tabs, TabsList, TabsTrigger } from "./components/ui/tabs"
import { Button } from "./components/ui/button"
import { Input } from "./components/ui/input"
import { Label } from "./components/ui/label"
import { NativeSelect, NativeSelectOption } from "./components/ui/native-select"
import { Slider } from "./components/ui/slider"
import { Switch } from "./components/ui/switch"
import { Separator } from "./components/ui/separator"

const system = matchMedia("(prefers-color-scheme: dark)")
const options = [
  {value:"light",title:"浅色",Icon:Sun},
  {value:"dark",title:"深色",Icon:Moon},
  {value:"system",title:"跟随系统",Icon:Monitor},
]
const fonts = [
  {value:"default",title:"默认 · Geist / Noto Sans SC",family:""},
  {value:"system",title:"系统字体",family:"system-ui, sans-serif"},
  {value:"serif",title:"衬线体",family:'Georgia, "Songti SC", SimSun, serif'},
  {value:"mono",title:"等宽体",family:'ui-monospace, Consolas, monospace'},
  {value:"custom",title:"自定义本机字体",family:""},
]
const defaults = {font:"default",custom:"",scale:100,bold:false,reduce:false,palette:defaultPalette}
const key = "sw.appearance"
const min=85, max=125, step=5
function readPreferences() {
  try {
    const saved=JSON.parse(localStorage.getItem(key) || "{}")
    return {
      font:fonts.find(f=>f.value===saved.font)?.value ?? defaults.font,
      custom:typeof saved.custom==="string" ? saved.custom.slice(0,80) : "",
      scale:Number.isInteger(saved.scale) && saved.scale>=min && saved.scale<=max && saved.scale%step===0 ? saved.scale : 100,
      bold:saved.bold===true,
      reduce:saved.reduce===true,
      palette:readPalette(saved.palette),
    }
  } catch { return defaults }
}
let preferences=readPreferences()
const stored = localStorage.getItem("sw.theme")
let mode = options.find(item=>item.value===stored)?.value ?? "dark"

function applyTypography() {
  const root=document.documentElement
  const {font,custom,scale,bold,reduce}=preferences
  const name=custom.trim()
  const family=font==="custom" && name ? JSON.stringify(name)+", var(--room-font)" :
    fonts.find(f=>f.value===font)?.family ?? ""
  root.style.setProperty("--font-sans",family)
  root.style.setProperty("--text-scale",String(scale/100))
  root.classList.toggle("bold-text",bold)
  root.classList.toggle("reduce-motion",reduce)
}
const isDark = () => mode==="system" ? system.matches : mode==="dark"
function subscribeTheme(update:()=>void) {
  document.addEventListener("theme-change",update)
  return ()=>document.removeEventListener("theme-change",update)
}
function applyTheme() {
  const dark=isDark()
  document.documentElement.classList.toggle("dark",dark)
  applyPalette(preferences.palette,dark)
  document.dispatchEvent(new Event("theme-change"))
}
export function initTheme() {
  applyTheme()
  applyTypography()
  system.addEventListener("change",()=>{if(mode==="system") applyTheme()})
}
export function Appearance() {
  const [value,set]=useState(mode)
  const [prefs,setPrefs]=useState(preferences)
  const dark=useSyncExternalStore(subscribeTheme,isDark)
  function change(patch:Partial<typeof defaults>) {
    preferences={...preferences,...patch}
    setPrefs(preferences)
    if(patch.palette) applyPalette(preferences.palette,isDark())
    applyTypography()
    localStorage.setItem(key,JSON.stringify(preferences))
  }
  function theme(next:string) {
    mode=next
    set(next)
    applyTheme()
    localStorage.setItem("sw.theme",next)
  }
  return <>
    <div className="grid gap-2">
      <h3 className="font-medium">外观主题</h3>
      <Tabs value={value} onValueChange={theme}>
        <TabsList aria-label="外观主题" className="w-full group-data-horizontal/tabs:h-16">
          {options.map(({value,title,Icon})=>
            <TabsTrigger className="flex-col gap-1 px-1" key={value} value={value}><Icon/>{title}</TabsTrigger>)}
        </TabsList>
      </Tabs>
    </div>
    <PaletteEditor value={prefs.palette} dark={dark} change={palette=>change({palette})}/>
    <div className="flex items-center gap-3 rounded-2xl bg-muted px-4 py-3">
      <span aria-hidden="true" className="palette-preview grid size-10 shrink-0 place-items-center rounded-full">
        <Play className="size-4 fill-current"/>
      </span>
      <div className="min-w-0 flex-1">
        <div className="text-lg font-semibold">夜间漫游</div>
        <p className="flex flex-wrap justify-between gap-x-3 text-xs tabular-nums">
          <span>SyncWave · 正在播放</span><span className="whitespace-nowrap">02:16 / 04:30</span>
        </p>
        <div className="mt-2 h-1 rounded-full bg-input"><div className="h-full w-1/2 rounded-full bg-primary"/></div>
      </div>
    </div>
    <Separator/>
    <div className="grid min-w-0 gap-2">
      <Label htmlFor="ui-font">界面字体</Label>
      <NativeSelect id="ui-font" className="w-full min-w-0" value={prefs.font} onChange={e=>change({font:e.target.value})}>
        {fonts.map(f=><NativeSelectOption key={f.value} value={f.value}>{f.title}</NativeSelectOption>)}
      </NativeSelect>
      {prefs.font==="custom" && <>
        <Input aria-label="本机字体名称" aria-describedby="font-hint" maxLength={80} placeholder="例如 Microsoft YaHei"
          value={prefs.custom} onChange={e=>change({custom:e.target.value})}/>
        <p id="font-hint" className="text-xs">输入已安装的字体名称。字体不可用时沿用默认字体。</p>
      </>}
    </div>
    <div className="grid gap-1">
      <div className="flex items-center justify-between font-medium">字号<output className="tabular-nums">{prefs.scale}%</output></div>
      <Slider className="h-6" thumbLabel="字号百分比" min={min} max={max} step={step} value={[prefs.scale]}
        onValueChange={([scale])=>change({scale})}/>
      <div className="flex justify-between text-xs text-muted-foreground"><span>{min}%</span><span>{max}%</span></div>
    </div>
    {([["bold","加粗文字"],["reduce","减少动画"]] as const).map(([field,label])=>
      <div key={field} className="flex items-center justify-between pr-2">
        <Label htmlFor={"ui-"+field}>{label}</Label>
        <Switch id={"ui-"+field} checked={prefs[field]} onCheckedChange={checked=>change({[field]:checked})}/>
      </div>)}
    <Separator/>
    <div className="flex flex-wrap items-center justify-between gap-2">
      <p className="text-xs">立即生效，仅保存在本机浏览器。</p>
      <Button variant="outline" size="sm" onClick={()=>{change(defaults);theme("dark")}}><RotateCcw/>恢复默认外观</Button>
    </div>
  </>
}

