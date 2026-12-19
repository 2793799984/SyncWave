import { useState, type CSSProperties } from "react"
import { hsl, rgb } from "d3-color"
import { Check, RotateCcw, SlidersHorizontal } from "lucide-react"
import { Button } from "./components/ui/button"
import { Input } from "./components/ui/input"
import { Slider } from "./components/ui/slider"

const presets = [
  {name:"藤紫",light:"#6743c0",dark:"#c4b5fd"},
  {name:"海蓝",light:"#215dcc",dark:"#85baff"},
  {name:"青瓷",light:"#00776c",dark:"#5cddc8"},
  {name:"松绿",light:"#367334",dark:"#9bd97b"},
  {name:"琥珀",light:"#985000",dark:"#ffbf69"},
  {name:"玫瑰",light:"#b52b60",dark:"#ff92b3"},
]

function fromHex(hex:string) {
  const {h,s,l}=hsl(hex)
  return {h:h||0,s:Math.min(1,s||0)*100,l:l*100}
}
type Color = ReturnType<typeof fromHex>
const toHex = ({h,s,l}:Color) => hsl(h,s/100,l/100).formatHex()
export const defaultPalette = {name:presets[0].name,tint:0,custom:null as Color|null}
type Palette = typeof defaultPalette

export function readPalette(saved?:Palette):Palette {
  if(!saved) return defaultPalette
  const {name,tint,custom}=saved
  const valid=(n:number,max=100)=>Number.isFinite(n) && n>=0 && n<=max
  const color=custom && valid(custom.h,360) && valid(custom.s) && valid(custom.l) ? custom : null
  return {
    name:presets.some(p=>p.name===name) || (name==="custom" && color) ? name : defaultPalette.name,
    tint:valid(tint) ? tint : 0,
    custom:color,
  }
}

function activeColor(palette:Palette,dark:boolean) {
  const preset=presets.find(p=>p.name===palette.name)
  return preset ? preset[dark?"dark":"light"] : toHex(palette.custom!)
}

function luminance(hex:string) {
  const {r,g,b}=rgb(hex)
  const linear=(v:number)=>v<=.04045 ? v/12.92 : ((v+.055)/1.055)**2.4
  return .2126*linear(r/255)+.7152*linear(g/255)+.0722*linear(b/255)
}

// Keep the chosen button fill exact. Text, charts and small controls need
// a contrasting shade even when the chosen color matches the page.
function highlight(hex:string,dark:boolean) {
  const shade=hsl(hex)
  while(dark ? luminance(hex)<.32 : luminance(hex)>.145) {
    shade.l+=dark ? .01 : -.01
    hex=shade.formatHex()
  }
  return hex
}

export function applyPalette(palette:Palette,dark:boolean) {
  const root=document.documentElement
  const hex=activeColor(palette,dark)
  const primary=palette.name==="custom" ? highlight(hex,dark) : hex
  const set=(name:string,value:string)=>root.style.setProperty("--"+name,value)
  set("color-primary",primary)
  set("color-primary-foreground",palette.name===defaultPalette.name ? "" : dark?"#101010":"#fff")
  set("button-color",hex)
  set("button-ink",hex===primary ? "var(--color-primary-foreground)" : luminance(hex)>.179?"#000":"#fff")
  root.classList.toggle("adjusted-accent",hex!==primary)

  // At full tint the surfaces still read as light or dark.
  const {r,g,b}=rgb(hex)
  const mix=(base:number,amount:number)=>{
    const channel=(v:number)=>base+(v-base)*amount*palette.tint/100
    return rgb(channel(r),channel(g),channel(b)).formatHex()
  }
  const background=mix(dark?10:255,.12)
  const panel=mix(dark?23:255,.08)
  const muted=mix(dark?38:245,.07)
  set("color-background",background)
  set("color-card",panel)
  set("color-popover",panel)
  set("color-sidebar",mix(dark?23:250,.10))
  set("color-muted",muted)
  set("color-secondary",muted)
  set("color-accent",mix(dark?38:237,.09))
  document.querySelector<HTMLMetaElement>('meta[name="theme-color"]')!.content=background
}

const hexPattern=/^#?[\da-f]{6}$/i
function CustomColor({color,change}:{color:Color,change:(next:Color)=>void}) {
  const [draft,setDraft]=useState<string|null>(null)
  const hex=toHex(color)
  const invalid=draft!==null && !hexPattern.test(draft)
  const stop=(s:number,l:number)=>toHex({...color,s,l})
  const channels = [
    ["h","色相",360,"#f00,#ff0,#0f0,#0ff,#00f,#f0f,#f00"],
    ["s","饱和度",100,stop(0,color.l)+","+stop(100,color.l)],
    ["l","明度",100,"#000,"+stop(color.s,50)+",#fff"],
  ] as const
  return <div className="grid min-w-0 grid-cols-1 gap-1 rounded-2xl border px-3 py-2">
    <div className="flex items-center justify-between gap-2">
      <label htmlFor="ui-hex" className="text-xs">自定义色</label>
      <div className="flex items-center gap-2">
        <span className="size-5 rounded-full border" style={{backgroundColor:hex}}/>
        <Input id="ui-hex" aria-label="主题色 HEX" autoComplete="off" spellCheck={false}
          className="w-28 font-mono uppercase" value={draft??hex} aria-invalid={invalid}
          onBlur={()=>setDraft(null)} onKeyDown={e=>{if(e.key==="Enter") e.currentTarget.blur()}}
          onChange={e=>{
            const value=e.target.value.trim()
            setDraft(value)
            if(hexPattern.test(value)) change(fromHex("#"+value.replace(/^#/,"")))
          }}/>
      </div>
    </div>
    {invalid && <span role="alert" className="text-xs text-destructive">请输入 6 位色值，例如 #38BDF8</span>}
    {channels.map(([key,label,max,gradient])=>
      <div key={key} className="flex items-center gap-3 text-xs" style={{"--gradient":gradient} as CSSProperties}>
        <span className="w-[3em] shrink-0">{label}</span>
        <Slider className="color-channel h-7 min-w-0" thumbLabel={label} max={max}
          value={[Math.round(color[key])]} onValueChange={([v])=>{setDraft(null);change({...color,[key]:v})}}/>
        <output className="w-[4em] shrink-0 text-right tabular-nums">{Math.round(color[key])}{key==="h"?"°":"%"}</output>
      </div>)}
  </div>
}

export function PaletteEditor({value,dark,change}:{value:Palette,dark:boolean,change:(next:Palette)=>void}) {
  const custom=value.name==="custom"
  return <div className="grid min-w-0 grid-cols-1 gap-2">
    <div className="flex items-center justify-between">
      <h3 className="font-medium">主题配色</h3>
      <Button size="xs" variant="ghost" className="text-muted-foreground" onClick={()=>change(defaultPalette)}>
        <RotateCcw/>重置配色
      </Button>
    </div>
    <div role="group" aria-label="主题配色" className="flex items-center justify-between">
      {presets.map(p=>
        <button key={p.name} aria-label={p.name} title={p.name} aria-pressed={value.name===p.name}
          className="grid h-10 w-10 min-w-0 place-items-center rounded-full focus-visible:outline-2"
          onClick={()=>change({...value,name:p.name})}>
          <span className="grid size-7 place-items-center rounded-full text-primary-foreground max-[370px]:size-6"
            style={{backgroundColor:p[dark?"dark":"light"]}}>
            {value.name===p.name && <Check className="size-4" strokeWidth={3}/>}
          </span>
        </button>)}
      <Button variant={custom?"secondary":"outline"} size="sm" aria-pressed={custom} className="px-2 max-[370px]:text-xs"
        onClick={()=>change({...value,name:"custom",custom:value.custom??fromHex(activeColor(value,dark))})}>
        <SlidersHorizontal className="max-[370px]:hidden"/>自定义
      </Button>
    </div>
    {custom && <CustomColor color={value.custom!} change={color=>change({...value,custom:color})}/>}
    <div className="flex items-center gap-3 text-xs">
      <span className="shrink-0">背景染色</span>
      <Slider className="h-7 min-w-0" thumbLabel="背景染色" value={[value.tint]}
        onValueChange={([tint])=>change({...value,tint})}/>
      <output className="w-[4em] shrink-0 text-right tabular-nums">{value.tint}%</output>
    </div>
  </div>
}
