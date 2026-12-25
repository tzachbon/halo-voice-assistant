// Changed for Halo from Mobile Dive (Apache 2.0). See ios/NOTICE.
//! Keep the PID binding local to this connection. No page content,
//! app catalog, labels, or field values are needed to detect app switches.
//! Only `flight_screen_elements` reads what stands on the screen, for Halo's
//! check before a touch. It is never logged and leaves this phone's memory
//! only as part of the owner's own session.
//! Lookups never hold the device while they wait, so a slow app in front can't
//! delay a tap. Inputs and lookups run side by side.
use super::{c_string, find_touchscreen, quoted, with_room, AdapterHandle, Link, RRDevice, RsdHandshake, Stop};
use ictl_ax::{guard, ObjectRef, Session};
use idevice::{core_device::{AppServiceClient, IndigoHidClient, UniversalHidServiceClient}, ReadWrite, RsdService as _};
use std::{collections::{HashMap, HashSet}, ffi::c_char, sync::Mutex, time::{Duration, Instant}};

type Ax = Session<Box<dyn ReadWrite>>;
type Status<T> = Result<T, &'static str>;

/// What a lookup needs of the device, taken once.
struct Way {
    device: usize,
    handle: AdapterHandle,
    handshake: RsdHandshake,
    port: u16,
    stop: Stop,
}
#[derive(Default)]
struct State {
    way: Option<Way>,
    ax: Option<Ax>,
    /// SpringBoard's process and, for this channel, its element.
    board: i64,
    root: Option<ObjectRef>,
    /// Whether a process draws web pages. Asked once for each.
    web: HashMap<i64, bool>,
}
pub struct FlightContext(Mutex<State>);

fn way(link: &Link, device: usize) -> Status<Way> {
    let port = link.handshake.services.get(ictl_ax::SERVICE).ok_or("ax-unavailable")?.port;
    Ok(Way { device, handle: link.handle.clone(), handshake: link.handshake.clone(), port, stop: Stop(link.stop.0) })
}
/// The programs that run now, by process. Their paths stay in here.
async fn programs(way:&Way)->Status<HashMap<i64,String>> {
    let (mut handle,mut handshake)=(way.handle.clone(),way.handshake.clone());
    let mut apps=AppServiceClient::connect_rsd(&mut handle,&mut handshake).await.map_err(|_|"programs")?;
    let all=apps.list_processes().await.map_err(|_|"programs")?;
    Ok(all.into_iter().filter_map(|p|Some((i64::from(p.pid),p.executable_url?.relative))).collect())
}
async fn learn(state:&mut State,unknown:impl IntoIterator<Item=i64>)->Status<()> {
    let list=programs(state.way.as_ref().ok_or("ax-unavailable")?).await?;
    state.board=list.iter().find(|(_,path)|path.ends_with("/SpringBoard.app/SpringBoard")).map(|(pid,_)|*pid).ok_or("programs")?;
    for pid in unknown {
        // A process that ended meanwhile is no web page.
        let web=list.get(&pid).is_some_and(|path|path.contains("com.apple.WebKit.WebContent"));
        state.web.insert(pid,web);
    }
    Ok(())
}
async fn elements(state:&mut State,budget:Duration)->Status<String> {
    let start=Instant::now();
    let left=||budget.saturating_sub(start.elapsed());
    if state.way.as_ref().ok_or("ax-unavailable")?.stop.raised() {return Err("stopped")}
    if state.board==0 {learn(state,[]).await?;}
    let mut kept=state.ax.take().filter(|ax|!ax.is_closed());
    let screen=loop {
        let reused=kept.is_some();
        let ax=match kept.take() {
            Some(ax)=>ax,
            None=>{
                state.root=None;
                let way=state.way.as_ref().ok_or("ax-unavailable")?;
                let stream:Box<dyn ReadWrite>=Box::new(way.handle.clone().connect(way.port).await.map_err(|_|"ax-connect")?);
                Ax::connect(stream,left()).await.map_err(|_|"ax-handshake")?
            }
        };
        match guard::read(&ax,state.board,&mut state.root,left()).await {
            Ok(screen)=>{if !ax.is_closed() {state.ax=Some(ax);}break screen}
            Err(why) if reused && guard::lost(&why)=>{}
            // SpringBoard may have restarted. Its process is looked up again next time.
            Err(why)=>{state.board=0;return Err(guard::reason(&why))}
        }
    };
    if state.way.as_ref().is_some_and(|way|way.stop.raised()) {return Err("stopped")}
    let strangers=screen.strangers();
    let unknown:Vec<i64>=strangers.iter().copied().filter(|pid|!state.web.contains_key(pid)).collect();
    if !unknown.is_empty() {learn(state,unknown).await?;}
    let web:HashSet<i64>=strangers.into_iter().filter(|pid|state.web.get(pid)==Some(&true)).collect();
    let home=screen.home(state.board);
    let (spots,gaps)=screen.spots(&web,home);
    Ok(written(screen.pid,home,&spots,&gaps,start.elapsed()))
}
/// Empty fields are left out, so that a long page stays small.
fn written(pid:i64,home:bool,spots:&[guard::Spot],gaps:&[&str],took:Duration)->String {
    let list:Vec<String>=spots.iter().map(|s|{
        let mut out=format!(r#"{{"label":{},"type":{}"#,quoted(&s.label),s.kind);
        if !s.id.is_empty() {out+=&format!(r#","id":{}"#,quoted(&s.id));}
        if s.traits!=0 {out+=&format!(r#","traits":{}"#,s.traits);}
        if let Some((x,y,w,h))=s.frame {out+=&format!(r#","frame":[{x:.1},{y:.1},{w:.1},{h:.1}]"#);}
        if let Some(parent)=s.parent {out+=&format!(r#","parent":{parent}"#);}
        if let Some(value)=&s.value {out+=&format!(r#","value":{}"#,quoted(value));}
        for (name,on) in [("focused",s.focused),("secure",s.secure),("over",s.over)] {if on {out+=&format!(r#","{name}":true"#);}}
        out+"}"
    }).collect();
    let gaps:Vec<String>=gaps.iter().map(|g|quoted(g)).collect();
    format!(r#"{{"ok":true,"pid":{pid},"home":{home},"complete":{},"gaps":[{}],"ms":{},"elements":[{}]}}"#,
        gaps.is_empty(),gaps.join(","),took.as_millis(),list.join(","))
}
async fn read(state:&mut State,budget:Duration)->Status<String> {
    let way=state.way.as_mut().ok_or("ax-unavailable")?;
    if way.stop.raised() {return Err("stopped")}
    // A channel that already failed answers at once. Open another in the same
    // lookup, and never keep one that didn't answer for the next.
    let mut kept=state.ax.take().filter(|ax|!ax.is_closed());
    let front=loop {
        let reused=kept.is_some();
        let ax=match kept.take() {
            Some(ax)=>ax,
            None=>{
                // An element belongs to its channel.
                state.root=None;
                let stream:Box<dyn ReadWrite>=Box::new(way.handle.connect(way.port).await.map_err(|_|"ax-connect")?);
                Ax::connect(stream,budget).await.map_err(|_|"ax-handshake")?
            }
        };
        match ax.frontmost_app_within(budget).await {
            Ok(front)=>{state.ax=Some(ax);break front}
            Err(_) if reused && ax.is_closed()=>{}
            Err(_)=>return Err("foreground"),
        }
    };
    let pid=front.pid;
    if pid<=0 {return Err("invalid-pid")}
    if way.stop.raised() {return Err("stopped")}
    Ok(format!(r#"{{"ok":true,"pid":{pid}}}"#))
}
fn error(reason:&str)->*mut c_char {
    c_string(format!(r#"{{"ok":false,"reason":{}}}"#,quoted(reason)))
}
unsafe fn fetch(ctx:*mut FlightContext,dev:*mut RRDevice,timeout_ms:u32,whole:bool)->*mut c_char {
    let (Some(ctx),Some(device))=(unsafe{ctx.as_ref()},unsafe{dev.as_ref()}) else{return error("invalid")};
    let budget=Duration::from_millis(u64::from(timeout_ms.min(6000)));
    let start=Instant::now();
    let answer=with_room(|| {
        let mut state=ctx.0.try_lock().map_err(|_|"busy".to_owned())?;
        let key=std::ptr::from_ref(device) as usize;
        if state.way.as_ref().is_some_and(|way|way.device!=key) {return Err("connection-changed".into())}
        if state.way.is_none() {
            // Held only to copy the address. An input under way ends first.
            state.way=Some(way(&device.link.lock().unwrap_or_else(|e|e.into_inner()),key)?);
        }
        let rem=budget.checked_sub(start.elapsed()).ok_or("timeout")?;
        device.runtime.block_on(async {
            let work=async {if whole {elements(&mut state,rem).await} else {read(&mut state,rem).await}};
            tokio::time::timeout(rem,work).await.map_err(|_|"timeout")?.map_err(str::to_owned)
        })
    });
    match answer {Ok(s)=>c_string(s),Err(reason)=>error(&reason)}
}
#[no_mangle]
pub extern "C" fn flight_context_new()->*mut FlightContext {Box::into_raw(Box::new(FlightContext(Mutex::default())))}
/// # Safety
/// Single owner, called only once, before disposing of the paired device.
#[no_mangle]
pub unsafe extern "C" fn flight_context_free(ctx:*mut FlightContext){
    if !ctx.is_null(){drop(unsafe{Box::from_raw(ctx)});}
}
/// # Safety
/// Both handles are live and for the same connection. One read at a time.
/// Inputs may run on another thread meanwhile.
#[no_mangle]
pub unsafe extern "C" fn flight_context_read(ctx:*mut FlightContext,dev:*mut RRDevice,ms:u32)->*mut c_char{
    unsafe{fetch(ctx,dev,ms,false)}
}
/// Every element of the app in front and of what the system shows over it, with names and places. Reads only.
/// # Safety
/// As `flight_context_read`, and never at the same time as it.
#[no_mangle]
pub unsafe extern "C" fn flight_screen_elements(ctx:*mut FlightContext,dev:*mut RRDevice,ms:u32)->*mut c_char{
    unsafe{fetch(ctx,dev,ms,true)}
}

/// Opens the touch and key channels before the first action needs them. Sends
/// no input. An action opens whatever is still missing itself.
/// # Safety
/// The device is live.
#[no_mangle]
pub unsafe extern "C" fn flight_warm(dev:*mut RRDevice)->bool {
    let Some(device)=(unsafe{dev.as_ref()}) else {return false};
    with_room(|| {
        let mut link=device.link.lock().unwrap_or_else(|e|e.into_inner());
        if link.stop.raised() {return Err("stopped".into())}
        let link=&mut *link;
        device.runtime.block_on(async {
            tokio::time::timeout(Duration::from_millis(1500),async {
                if link.hid.is_none() {link.hid=UniversalHidServiceClient::connect_rsd(&mut link.handle,&mut link.handshake).await.ok();}
                if link.hid.is_some() && link.touchscreen.is_none() {link.touchscreen=find_touchscreen(link).await;}
                if link.keys.is_none() {link.keys=IndigoHidClient::connect_rsd(&mut link.handle,&mut link.handshake).await.ok();}
                link.hid.is_some() && link.touchscreen.is_some() && link.keys.is_some()
            }).await.map_err(|_|"timeout".to_owned())
        })
    }).unwrap_or(false)
}
