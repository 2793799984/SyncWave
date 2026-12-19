import { Tuning } from "./tuning"
import { createRoot } from "react-dom/client"
import { flushSync } from "react-dom"
import { Button } from "./components/ui/button"
import { Input } from "./components/ui/input"
import { Label } from "./components/ui/label"
import { NativeSelect } from "./components/ui/native-select"
import { Textarea } from "./components/ui/textarea"
import { Checkbox } from "./components/ui/checkbox"
import { Item,ItemTitle,ItemContent,ItemDescription,ItemMedia } from "./components/ui/item"
import { Dialog,DialogContent,DialogHeader,DialogTitle } from "./components/ui/dialog"
import { AlertDialog,AlertDialogContent,AlertDialogHeader,AlertDialogTitle,AlertDialogDescription,
  AlertDialogFooter,AlertDialogCancel,AlertDialogAction } from "./components/ui/alert-dialog"
import { Choices } from "./controls"
import { Appearance } from "./appearance"
import { Accordion, AccordionItem, AccordionTrigger, AccordionContent } from "./components/ui/accordion"
import { ArrowLeft, Bookmark, CircleCheck, Link2, ListMusic, ListPlus, LogOut, QrCode, Cast, Copy, Music, Radio, X, ShieldCheck, Smartphone, WifiOff } from "lucide-react"

// Share the platform-specific instructions and translations with the iOS template.
function settings(template:HTMLElement) {
  const content = (selector:string) => template.querySelector(selector)?.textContent
  const section = (name:string, children:React.ReactNode) =>
    <section data-sheet={name} data-title={name==="appearance"?"设置":template.querySelector<HTMLElement>('[data-sheet='+name+']')!.dataset.title}
      className="flex min-w-0 flex-col gap-4 [&_p]:text-muted-foreground [&_p]:leading-relaxed">{children}</section>
  return <>
    {section("appearance",<Appearance/>)}
    {section("invite",<>
      <Choices id="install-tabs" items={[["tab-listen",<><QrCode/>加入房间</>],["tab-apk",<><Smartphone/>安装安卓版</>]]}/>
      <p id="qr-detail"/>
      <p id="no-wifi" className="grid justify-items-center gap-3 rounded-2xl bg-muted p-5 text-center"><WifiOff className="text-primary"/>{content("#no-wifi")}</p>
      <div id="address-box" className="grid min-w-0 gap-3">
        <div className="invite-ticket">
          <div className="invite-scan"><canvas id="qr" aria-label="房间邀请二维码"/></div>
          <button type="button" id="pin-box" aria-label="复制房间码" title="复制房间码">
            <span>房间码</span><b id="room-code"/><Copy aria-hidden="true" size={16}/>
          </button>
          <div className="installer-info"><span>安卓安装包</span><b>APK</b><Smartphone size={16}/></div>
        </div>
        <div className="relative min-w-0">
          <Link2 className="pointer-events-none absolute top-1/2 left-3 z-10 size-4 -translate-y-1/2 text-muted-foreground"/>
          <NativeSelect className="w-full" id="address" aria-label="局域网地址"/>
        </div>
        <Button id="copy" className="w-full"><Copy/><span id="copy-title"/></Button>
        <p className="flex items-start justify-center gap-1.5 text-xs"><ShieldCheck className="mt-0.5 size-4 shrink-0"/><span id="qr-note"/></p>
      </div>
    </>)}
    {section("adjust",<Tuning/>)}
    {section("share",<>
      <Button id="music-share" variant="secondary" hidden>{content("#music-share")}</Button>
      <Choices items={[["tab-share","音乐 App"],["tab-direct","音频直链"]]}/>
      <p id="paste-tip"/>
      <Textarea id="paste" rows={4} autoComplete="off" autoCapitalize="off" spellCheck={false} placeholder="粘贴分享文案或链接" aria-label="歌曲链接"/>
      <p className="text-xs" id="link-note"/>
      <Button id="submit-link">发送到房间</Button>
      <Button variant="ghost" id="cast-help"><Cast/>使用 DLNA 投放</Button>
    </>)}
    {section("music",<>
      <Choices items={[["cloud","网易云音乐"],["soda","汽水音乐"]]}/>
      <div className="flex flex-wrap items-center gap-2">
        <div hidden id="music-connected" role="status" className="mr-auto flex items-center gap-1.5 text-xs">
          <CircleCheck className="size-4 text-emerald-500"/><span id="music-account"/>
          <Button size="xs" variant="ghost" id="music-out" className="text-muted-foreground hover:text-destructive"><LogOut/>断开</Button>
        </div>
        <p id="music-tip" className="w-full text-xs"/>
        <Button size="sm" id="music-lists"><ListMusic/>我的歌单</Button>
        <Button size="sm" variant="outline" id="music-saved" hidden><Bookmark/>收藏的歌单</Button>
        <Button size="sm" variant="outline" id="music-login"><QrCode/><span id="music-login-label">扫码登录</span></Button>
      </div>
      <div className="flex items-center gap-2">
        <div className="relative flex-1">
          <Link2 className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground"/>
          <Input id="music-url" autoComplete="off" placeholder="粘贴歌曲或歌单链接" aria-label="音乐链接" className="pl-9"/>
        </div>
        <Button variant="secondary" id="resolve" className="shrink-0">解析链接</Button>
      </div>
      <div id="music-qr-wrap" hidden className="flex flex-col items-center gap-2 rounded-xl border border-border/60 bg-muted/30 p-4">
        <canvas id="music-qr" hidden className="mx-auto w-48 max-w-full rounded-xl bg-white p-2.5 shadow-sm"/>
        <img id="soda-qr" hidden alt="汽水登录二维码" className="mx-auto w-48 rounded-xl bg-white p-2.5 shadow-sm"/>
      </div>
      <p role="status" id="music-status" className="rounded-lg border border-border/50 bg-muted/40 px-3 py-2 text-xs break-all empty:hidden data-[tone=error]:border-destructive/30 data-[tone=error]:bg-destructive/10 data-[tone=error]:text-destructive"/>
      <div id="music-rows" hidden>
        <div id="music-library" hidden>
          <div className="flex items-center justify-between gap-2">
            <strong id="music-count" className="text-xs font-medium text-muted-foreground"/>
            <Input type="search" id="music-filter" aria-label="筛选歌单" placeholder="筛选歌单" className="h-8 min-w-0 flex-1 text-xs"/>
          </div>
          <div className="music-scroll">
            <div id="music-playlists"/>
            <p id="music-empty" hidden className="py-4 text-center text-xs">没有匹配的歌单</p>
            <Button variant="ghost" id="music-list-more" className="w-full" hidden>加载更多歌单</Button>
          </div>
        </div>
        <div id="music-detail">
          <div id="music-placeholder"><ListMusic className="size-8"/>选择歌单查看歌曲</div>
          <div id="music-heading" hidden className="flex flex-wrap items-center gap-2">
            <Button variant="ghost" size="sm" id="music-back" hidden><ArrowLeft/>歌单</Button>
            <strong id="music-name" className="min-w-0 flex-auto truncate font-medium"/>
            <Button size="sm" id="music-batch" hidden><ListPlus/><span id="music-batch-label"/></Button>
            <Button size="sm" id="music-stop" hidden variant="outline">停止添加</Button>
          </div>
          <div className="music-scroll">
            <div id="music-tracks"/>
            <Button variant="secondary" id="music-more" className="w-full" hidden>加载更多</Button>
          </div>
        </div>
      </div>
      <p className="border-t border-border/50 pt-3 text-[11px] leading-relaxed text-muted-foreground/75">{content("[data-sheet=music] .fine")}</p>
    </>)}
    {section("source",<>
      <Button variant="secondary" id="music-source" hidden>{content("#music-source")}</Button>
      <Item variant="muted"><ItemMedia><Music/></ItemMedia><ItemContent><ItemTitle>同步播放</ItemTitle>
        <ItemDescription className="line-clamp-none">{content(".option p")}</ItemDescription></ItemContent></Item>
      <Button variant="outline" id="source-add">选择本机歌曲</Button>
      <Item variant="muted"><ItemMedia><Cast/></ItemMedia><ItemContent><ItemTitle>DLNA 投放</ItemTitle>
        <ItemDescription className="line-clamp-none" id="cast-note"/></ItemContent></Item>
      <Button variant="outline" id="cast-toggle">开启 DLNA</Button>
      <Item variant="muted"><ItemMedia><Radio/></ItemMedia><ItemContent><ItemTitle>Android 实时转播</ItemTitle>
        <ItemDescription className="line-clamp-none" id="live-note"/></ItemContent></Item>
      {["hardware","keys"].map(key=><Label key={key} id={"link-"+key} className="leading-relaxed"><Checkbox id={key}/>{content("#link-"+key)}</Label>)}
      <Button id="live-toggle">开始实时转播</Button>
      <p id="live-limit" className="text-xs">{content("#live-limit")}</p>
      <Button variant="outline" id="native-join" hidden>{content("#native-join")}</Button>
    </>)}
    {section("help",<>
      <Item variant="muted">
        <ItemContent><ItemTitle>第一次使用？先听一首歌</ItemTitle>
          <ItemDescription className="line-clamp-none">点下方「播放试听」，确认有声音。再点右上角「邀请设备」，让另一台手机连上同一个 Wi-Fi，扫码后点「加入并开启声音」。</ItemDescription>
        </ItemContent>
      </Item>
      <div className="flex gap-2">
        <Button id="guide-demo" className="flex-1">播放试听</Button>
        <Button id="guide-music" className="flex-1" hidden variant="outline">添加歌单</Button>
      </div>
      <Accordion type="single" collapsible defaultValue="music">
        <AccordionItem value="music">
          <AccordionTrigger>怎么把网易云歌单加进房间？</AccordionTrigger>
          <AccordionContent>
            <ol className="list-decimal space-y-2 pl-5 text-muted-foreground">
              <li>在创建房间的设备上，打开左上角侧栏，点「添加歌单」。也可以从「播放队列」进入。</li>
              <li>选「网易云音乐」，点「扫码登录」。用手机上的网易云音乐扫一扫并确认。公开歌单也可以粘贴分享链接，点「解析链接」。</li>
              <li>看到「登录成功」后，点歌单名称，再点「加入队列」。房间最多放 40 首，已在播放的歌会继续播放。想马上听某一首，直接点歌名。</li>
            </ol>
          </AccordionContent>
        </AccordionItem>
        <AccordionItem value="sync">
          <AccordionTrigger>两台设备一前一后播放、不同步怎么办？</AccordionTrigger>
          <AccordionContent>
            <ol className="list-decimal space-y-2 pl-5 text-muted-foreground">
              <li><strong className="font-medium text-foreground">自动声学校准（推荐）</strong>：把几台设备靠近放在一起并保持安静，在「调校本机」开启「自动调节出声时间」。如果仍有回声，在建房端点「声学校准」并确认使用麦克风，每台约需 4 秒。</li>
              <li><strong className="font-medium text-foreground">手动微调出声时间</strong>：在偏快或偏慢那台设备上打开「调校」，点「播放校准音」，边听节拍边拖动「出声时间微调」（或点 −1 / +1）：本机比另一台先响就调正值（+），后响就调负值（−），直到两台节拍叠成一声；调乱了可点「恢复默认」。</li>
              <li><strong className="font-medium text-foreground">检查蓝牙与音源模式</strong>：蓝牙耳机/音箱自带 100–300ms 延迟，建议改用机身扬声器或有线耳机，或用上面的微调补偿；「Android 实时转播」会比原 App 略慢，可在「调校」里适当减小「转播缓冲」，追求无回声建议改用「同步播放」（本地歌曲或在线歌单）。</li>
              <li><strong className="font-medium text-foreground">保持网络稳定</strong>：让所有设备连在同一个 5GHz Wi-Fi 或同一热点下，等待状态显示「时钟已同步」后再微调。</li>
            </ol>
          </AccordionContent>
        </AccordionItem>
        {[
          ["找不到歌单入口，怎么点歌？","只有创建房间的设备能管理在线账号。其他设备可以在「队列」点「分享点歌」，粘贴音乐 App 的分享链接，点「发送到房间」，请建房的人处理。"],
          ["怎么播放本地音乐？","在「播放队列」点「添加歌曲」，选择设备里的音频文件。上传完成后，点队列中的歌名即可播放。小屏幕先点顶部「队列」。"],
          ["另一台设备没声音怎么办？","确认两台设备连着同一个 Wi-Fi，分别检查系统音量和播放器是否静音。iPhone 请保持 Safari 在前台，锁屏或切换应用后返回点一下播放即可恢复。"],
          ["为什么有些歌加不进去？","平台可能只允许在原 App 播放，汽水音乐也可能只提供试听。可以改用本地文件，或在「音源」查看投放方式。"],
          ["怎样断开账号或退出房间？","登录信息加密保存在建房设备上，重启后自动恢复。在「在线音乐」选择对应平台，点「断开」即可清除。本页底部可以退出房间。请只在可信的 Wi-Fi 下使用，别公开房间码。同房间的人可以控制播放和获取队列音频，关闭建房服务会清空临时队列。"]
        ].map(([title,body])=><AccordionItem key={title} value={title}>
          <AccordionTrigger>{title}</AccordionTrigger><AccordionContent><p>{body}</p></AccordionContent>
        </AccordionItem>)}
      </Accordion>
      <Button id="updates" variant="secondary" hidden>版本与自动更新</Button>
      <Button id="exit" variant="destructive">退出房间</Button>
    </>)}
  </>
}

// Keep the form mounted while closed so room events can update it and QR login
// retains its canvas. Radix owns focus, Escape, backdrop and the dialog portal.
export function mountSettings() {
  const template=document.getElementById("sheet")!
  const body=document.createElement("div")
  body.id="sheet-body"
  body.className="min-h-0 overflow-y-auto overscroll-contain px-1 pb-2"
  const root=createRoot(body)
  const sheet=document.createElement("div")
  sheet.id="sheet"
  sheet.hidden=true
  template.replaceWith(sheet)
  sheet.append(body)
  const overlay=document.createElement("div")
  document.body.append(overlay)
  const dialogs=createRoot(overlay)
  let title="", confirmAction: (()=>void)|undefined, message=""
  function close() {
    if(confirmAction) { confirmAction=undefined; render(); return }
    if(!title) return
    title=""
    sheet.append(body)
    sheet.dispatchEvent(new Event("close"))
    render()
  }
  function attach(el:HTMLElement|null) { if(el) el.append(body) }
  function render(){
    flushSync(()=>dialogs.render(<>
      <Dialog open={!!title} onOpenChange={open=>{if(!open) close()}}>
        <DialogContent showCloseButton={false} aria-describedby={undefined} className="max-h-[90dvh] grid-rows-[auto_minmax(0,1fr)]">
          <DialogHeader className="flex-row items-center justify-between">
            <DialogTitle id="sheet-title">{title}</DialogTitle>
            <Button aria-label="关闭" id="close" variant="secondary" size="icon-sm" onClick={close}><X/></Button>
          </DialogHeader>
          {/* Reattach on a quick reopen while Radix is still animating the previous close. */}
          <div className="grid min-h-0 min-w-0" ref={title ? attach : undefined}/>
        </DialogContent>
      </Dialog>
      <AlertDialog open={!!confirmAction} onOpenChange={open=>{if(!open){confirmAction=undefined;render()}}}>
        <AlertDialogContent><AlertDialogHeader><AlertDialogTitle>确认操作</AlertDialogTitle>
          <AlertDialogDescription className="break-all">{message}</AlertDialogDescription></AlertDialogHeader>
          <AlertDialogFooter><AlertDialogCancel>取消</AlertDialogCancel>
            <AlertDialogAction onClick={()=>confirmAction?.()}>确认</AlertDialogAction></AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </>))
  }
  flushSync(()=>root.render(settings(template)))
  return {
    open:()=>!!title || !!confirmAction, close,
    show(label:string){title=label;render()},
    confirm(text:string,action:()=>void){message=text;confirmAction=action;render()}
  }
}
