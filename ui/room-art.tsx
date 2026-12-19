import { WifiOff } from "lucide-react"

function Star({x,y,r=7,fill="currentColor"}) {
  return <path transform={`translate(${x} ${y}) scale(${r/10})`} fill={fill}
    d="M0-10 Q1-1 10 0 Q1 1 0 10 Q-1 1-10 0 Q-1-1 0-10"/>
}

function Ticket() {
  return <svg className="ticket" viewBox="0 0 260 124">
    <defs>
      <linearGradient id="ticket-face" x2="1" y2="1">
        <stop stopColor="#fff1cf"/><stop offset=".45" stopColor="#ffc797"/><stop offset="1" stopColor="#fa829d"/>
      </linearGradient>
      <path id="ticket-shape" d="M65 25h130q9 0 9 9v20a8 8 0 0 0 0 16v20q0 9-9 9H65q-9 0-9-9V70a8 8 0 0 0 0-16V34q0-9 9-9"/>
    </defs>
    <use href="#ticket-shape" transform="rotate(9 130 62)" fill="#8766d6" stroke="#cdb9ff"/>
    <g transform="rotate(-10 130 62)">
      <use href="#ticket-shape" fill="url(#ticket-face)" stroke="#ffdfce"/>
      <path d="M162 26v72" stroke="#703c60" strokeDasharray="3 4" opacity=".65"/>
      <g fill="#432648">
        <path d="M81 67V44l22-4v23c0 7-14 10-14 3 0-4 5-6 10-6V48l-14 3v16c0 7-14 10-14 3 0-4 5-6 10-6"/>
        <text x="113" y="55" fontFamily="Geist,sans-serif" fontSize="10" fontWeight="800">LIVE</text>
        <path d="M113 61h34v2h-34zM113 67h24v2h-24z" opacity=".55"/>
        {[0,1,2,3,4,5].map(i=><circle key={i} cx={78+i*13} cy="85" r="3"/>)}
        {[2,1,4,1,2,3,1,1,4,2,1].map((h,i)=><rect key={i} x="174" y={39+i*4.5} width="17" height={h}/>)}
      </g>
    </g>
    <Star x={37} y={35} r={10}/><Star x={222} y={76} r={9} fill="#ffa987"/>
    <Star x={233} y={61} r={4}/><circle cx="44" cy="87" r="2.5" fill="#fa9b87"/>
  </svg>
}

function Connecting() {
  return <svg className="connecting" viewBox="0 0 260 124">
    <defs>
      <linearGradient id="device-screen" x2=".9" y2="1">
        <stop stopColor="#173b58"/><stop offset="1" stopColor="#347b90"/>
      </linearGradient>
    </defs>
    <path className="link-dots" d="M80 41C100-3 171-2 190 41" fill="none" stroke="currentColor" strokeWidth="4" strokeLinecap="round" strokeDasharray="1 11"/>
    <g fill="url(#device-screen)" stroke="#7bd8d7" strokeWidth="2">
      <rect x="37" y="46" width="89" height="54" rx="6"/>
      <rect x="169" y="37" width="43" height="72" rx="8"/>
    </g>
    <path fill="#9ce8db" d="M27 97h109q0 8-8 8H35q-8 0-8-8"/>
    <path d="M184 42h13m-13 61h13" stroke="#a9f9ed" strokeWidth="2" strokeLinecap="round"/>
    {[81,190].map(x=><g key={x} transform={`translate(${x} 72)`}>
      <circle r="15" fill="#9df5e2"/><path d="M-4-6L6 0-4 6Z" fill="#174859"/>
    </g>)}
    <circle cx="136" cy="20" r="12" fill="#67e4cb" opacity=".24"/>
    <circle cx="136" cy="20" r="6" fill="currentColor"/>
  </svg>
}

function Stereo() {
  return <svg className="stereo" viewBox="0 0 260 124">
    <defs>
      <linearGradient id="radio-case" x2=".3" y2="1">
        <stop stopColor="#ede6ff"/><stop offset="1" stopColor="#a590ee"/>
      </linearGradient>
    </defs>
    <path d="M78 38V22q0-6 6-6h92q6 0 6 6v16" stroke="#9384cf" strokeWidth="7" fill="none"/>
    <rect x="48" y="33" width="164" height="77" rx="12" fill="#7662bb"/>
    <rect x="48" y="30" width="164" height="76" rx="12" fill="url(#radio-case)"/>
    {[79,181].map(x=><g key={x}>
      <circle cx={x} cy="71" r="24" stroke="#fff" strokeOpacity=".6" fill="#28233f"/>
      <circle cx={x} cy="71" r="18" stroke="#7767af" strokeWidth="2" fill="#423962"/>
      <circle cx={x} cy="71" r="8" fill="#fbb28d"/>
    </g>)}
    <rect x="107" y="47" width="46" height="24" rx="4" fill="#2d2945"/>
    <path d="M113 54h34m-34 6h34" stroke="#af9bfe" strokeDasharray="1 3"/>
    <path d="M139 51v15" stroke="#ffa679" strokeWidth="2"/>
    <rect x="111" y="79" width="38" height="9" rx="3" fill="#55487d"/>
    <path d="M120 80v7m10-7v7m10-7v7" stroke="#b2a0ed" strokeWidth="2"/>
    <path d="M33 61l-9-4m9 19-9 4m203-19 9-4m-9 19 9 4" stroke="currentColor" strokeWidth="3" strokeLinecap="round"/>
  </svg>
}

function Album() {
  return <svg className="album" viewBox="0 0 260 124">
    <defs>
      <linearGradient id="album-sky" x2=".2" y2="1">
        <stop stopColor="#8b72fa"/><stop offset=".6" stopColor="#f7a3bb"/><stop offset="1" stopColor="#ffd598"/>
      </linearGradient>
      <linearGradient id="disc-shine" x2=".7" y2="1">
        <stop stopColor="#11101e"/><stop offset=".33" stopColor="#4c4564"/><stop offset=".51" stopColor="#131221"/><stop offset="1" stopColor="#302b46"/>
      </linearGradient>
      <clipPath id="sleeve"><rect x="57" y="15" width="94" height="94" rx="6"/></clipPath>
    </defs>
    <g transform="translate(158 62)">
      <circle r="47" fill="url(#disc-shine)" stroke="#8d84ae"/>
      {[23,26,29,35,38,41,44].map(r=><circle key={r} r={r} fill="none" stroke="#d4cfff" opacity=".22" strokeWidth=".7"/>)}
      <circle r="18" fill="#b6a0ff"/><circle r="14" fill="none" stroke="#977ddc"/><circle r="4" fill="#1c132c"/>
    </g>
    <g transform="rotate(-7 105 62)" clipPath="url(#sleeve)">
      <rect x="57" y="15" width="94" height="94" fill="url(#album-sky)"/>
      <circle cx="110" cy="56" r="19" fill="#fff2c0"/>
      <path d="M50 70L81 46L106 73L135 54L161 68V112H50" fill="#7854b0"/>
      <path d="M50 67Q84 56 110 82L156 59V112H50" fill="#492c79"/>
      <path d="M51 94Q82 65 118 91T157 86V111H51" fill="#29214a"/>
      <Star x={80} y={33} r={5} fill="white"/>
    </g>
    <Star x={207} y={23} r={9}/><Star x={223} y={37} r={4}/>
    <Star x={38} y={83} r={7} fill="#fca6bb"/>
  </svg>
}

export function RoomArt() {
  const bars = [4,8,5,13,21,10,6,17,32,46,26,12,7,15,9,4]
  return <div className="room-art" aria-hidden="true">
    <Ticket/><Connecting/><Stereo/><Album/>
    <div className="room-signal">
      {[-1,1].map(side=><svg key={side} viewBox="0 0 96 48" width="96" height="48">
        {bars.map((height,i)=><rect key={i} x={6*i} y={24-height/2} width="3" height={height}
          rx="1.5" fill="currentColor" opacity={0.13+i*0.045}/>)}
      </svg>)}
      <span><WifiOff size={30} strokeWidth={1.75}/></span>
    </div>
  </div>
}
