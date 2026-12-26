//! What stands on the screen right before a touch: the app in front, and what the system shows over it.
//! Halo leaves a touch to the user when a reading is not complete, so everything that can't be placed says so.

use std::collections::{HashMap, HashSet};
use std::time::Duration;

use tokio::io::{AsyncRead, AsyncWrite};
use tokio::time::Instant;

use crate::archive::ObjectRef;
use crate::session::{Session, WalkCutoff};
use crate::tree::{Element, attr, trait_bit};
use crate::{AxError, Result};

type Frame = (f64, f64, f64, f64);

/// A long web page has more. It is then cut, and says so.
const LIMIT: usize = 1500;
/// Status bar, banners and alerts
const OVER_LIMIT: usize = 200;

// XCUIElementType
const ICON: i64 = 44;
const TEXT_FIELD: i64 = 49;
const SECURE_FIELD: i64 = 50;
const TEXT_VIEW: i64 = 52;
/// Button, radio button, check box, pop-up, combo, menu and toolbar button, key, slider, segments, switch, toggle, link,
/// icon, menu item, stepper, cell and tab
const PRESSED: [i64; 18] = [9, 10, 12, 14, 15, 16, 17, 20, 33, 37, 40, 41, 42, 44, 54, 75, 79, 80];

/// The two trees as the phone gave them
#[derive(Debug, Default)]
pub struct Screen {
    pub pid: i64,
    pub app: Vec<Element>,
    /// What SpringBoard shows over the app, without the status bar
    pub over: Vec<Element>,
    /// Why this is not all of it. Empty when it is.
    pub gaps: Vec<&'static str>,
}

/// One element with its place in screen points
#[derive(Debug, Clone, PartialEq)]
pub struct Spot {
    pub label: String,
    pub id: String,
    pub kind: i64,
    pub traits: u64,
    /// None when nobody knows where it is
    pub frame: Option<Frame>,
    pub parent: Option<usize>,
    pub focused: bool,
    pub secure: bool,
    /// Only for a text field or text view that hides nothing
    pub value: Option<String>,
    /// Drawn by the system over the app
    pub over: bool,
}

fn why(cut: WalkCutoff) -> &'static str {
    match cut {
        WalkCutoff::ElementLimit => "too-many",
        WalkCutoff::Timeout => "timeout",
        WalkCutoff::DepthLimit => "too-deep",
        WalkCutoff::Unreadable => "unreadable",
    }
}

/// Reads the app in front, then what the system shows over it, and then checks that the app is still in front.
/// `board` is SpringBoard's process, and `root` its element, kept between readings of one session.
pub async fn read<S: AsyncRead + AsyncWrite + Unpin + Send + 'static>(
    s: &Session<S>,
    board: i64,
    root: &mut Option<ObjectRef>,
    budget: Duration,
) -> Result<Screen> {
    let end = Instant::now() + budget;
    let left = || end.saturating_duration_since(Instant::now());
    let front = s.frontmost_app_within(left()).await?;
    let (app, cut) = s.walk_report_attrs(front, LIMIT, left(), 0, &attr::GUARD).await?;
    let mut gaps: Vec<&'static str> = cut.map(why).into_iter().collect();
    // Only the app itself, and nothing in it: iOS answers like this for an app that it can't read.
    if app.len() < 2 && gaps.is_empty() {
        gaps.push("empty");
    }
    let mut over = Vec::new();
    if front.pid != board && gaps.is_empty() {
        let top = match *root {
            Some(top) if top.pid == board => top,
            _ => *root.insert(s.app_object_within(board, left()).await?),
        };
        let (found, cut) = s.walk_report_attrs(top, OVER_LIMIT, left(), trait_bit::STATUS_BAR, &attr::GUARD).await?;
        if found.is_empty() {
            // A SpringBoard that restarted has another element.
            *root = None;
            gaps.push("system");
        } else {
            gaps.extend(cut.map(why));
        }
        over = found;
    }
    if gaps.is_empty() && s.frontmost_app_within(left()).await?.pid != front.pid {
        gaps.push("switched");
    }
    Ok(Screen { pid: front.pid, app, over, gaps })
}

fn pressed(e: &Element) -> bool {
    PRESSED.contains(&e.xc_type) || e.traits & (trait_bit::BUTTON | trait_bit::LINK | trait_bit::KEYBOARD_KEY) != 0
}
/// Whether a touch could mean this element, so its place has to be known
fn matters(e: &Element) -> bool {
    pressed(e) || field(e) || !e.label.trim().is_empty()
}
fn field(e: &Element) -> bool {
    matches!(e.xc_type, TEXT_FIELD | SECURE_FIELD | TEXT_VIEW) || e.traits & (trait_bit::SECURE | trait_bit::TEXT_FIELD | trait_bit::SEARCH_FIELD) != 0
}
fn solid(frame: Option<Frame>) -> Option<Frame> {
    frame.filter(|(x, y, w, h)| [x, y, w, h].iter().all(|n| n.is_finite()) && *w >= 0.0 && *h >= 0.0)
}

impl Screen {
    /// Processes in the app's tree that are not the app. Their frames mean different things.
    pub fn strangers(&self) -> HashSet<i64> {
        self.app.iter().map(Element::pid).filter(|p| *p != self.pid).collect()
    }

    /// Whether this is the Home Screen. SpringBoard is also in front while it asks something over an app, as for Face ID.
    /// Then there are no icons, and nothing without a place is a widget.
    pub fn home(&self, board: i64) -> bool {
        self.pid == board && self.app.iter().any(|e| e.xc_type == ICON)
    }

    /// Places everything. `web` are WebKit's page processes, whose frames are on the screen already. Every other process
    /// counts from the view that hosts it. On the Home Screen (`home`) widgets have no host, and are listed without a place.
    pub fn spots(&self, web: &HashSet<i64>, home: bool) -> (Vec<Spot>, Vec<&'static str>) {
        let mut gaps = self.gaps.clone();
        let places = self.places(web);
        let mut spots = Vec::with_capacity(self.app.len() + self.over.len());
        for (e, frame) in self.app.iter().zip(places) {
            if frame.is_none() && matters(e) && !(home && e.pid() != self.pid) {
                gaps.push("unplaced-app");
            }
            spots.push(spot(e, frame, e.parent, false));
        }
        // The status bar stands beside the app, not over it. SpringBoard's own element comes first and is no thing.
        let start = spots.len();
        let mut at = vec![None; self.over.len()];
        for (i, e) in self.over.iter().enumerate().skip(1) {
            if e.traits & trait_bit::STATUS_BAR != 0 {
                continue;
            }
            // What another process draws in an alert or banner has a host too, and there Halo doesn't guess.
            let frame = solid(e.frame).filter(|_| e.pid() == self.over[0].pid());
            if frame.is_none() && matters(e) {
                gaps.push("unplaced-over");
            }
            at[i] = Some(spots.len());
            let parent = e.parent.and_then(|p| at[p]);
            spots.push(spot(e, frame, parent, true));
        }
        // Views without a name that only hold the status bar are no alert.
        if !self.over.iter().enumerate().any(|(i, e)| at[i].is_some() && matters(e)) {
            spots.truncate(start);
        }
        gaps.sort_unstable();
        gaps.dedup();
        (spots, gaps)
    }

    fn places(&self, web: &HashSet<i64>) -> Vec<Option<Frame>> {
        let mut places: Vec<Option<Frame>> = Vec::with_capacity(self.app.len());
        // The nearest view above each element that shows another process
        let mut hosts: Vec<Option<Option<Frame>>> = Vec::with_capacity(self.app.len());
        // Some processes come right after their host instead of under it.
        let mut before: Option<Option<Frame>> = None;
        let mut beside: HashMap<i64, Option<Frame>> = HashMap::new();
        for e in &self.app {
            let above = e.parent.and_then(|p| hosts[p]);
            let own = solid(e.frame);
            let place = if e.pid() == self.pid || web.contains(&e.pid()) {
                own
            } else {
                let host = above.unwrap_or_else(|| match before {
                    // Two hosts for one process: which of them this belongs to is a guess.
                    Some(host) => {
                        let known = beside.entry(e.pid()).or_insert(host);
                        if *known != host {
                            *known = None;
                        }
                        *known
                    }
                    None => beside.get(&e.pid()).copied().flatten(),
                });
                match (own, host) {
                    (Some((x, y, w, h)), Some((a, b, across, down))) if w <= across + 1.0 && h <= down + 1.0 => {
                        Some((x + a, y + b, w, h))
                    }
                    _ => None,
                }
            };
            let shows = e.traits & trait_bit::REMOTE_HOST != 0;
            if shows {
                before = Some(place);
            } else if e.pid() == self.pid {
                before = None;
            }
            hosts.push(if shows { Some(place) } else { above });
            places.push(place);
        }
        places
    }
}

fn spot(e: &Element, frame: Option<Frame>, parent: Option<usize>, over: bool) -> Spot {
    let secure = e.xc_type == SECURE_FIELD || e.traits & trait_bit::SECURE != 0;
    let field = matches!(e.xc_type, TEXT_FIELD | TEXT_VIEW) && !secure;
    // An empty field says its placeholder as its value.
    let value = field.then(|| if e.value == e.placeholder { String::new() } else { e.value.clone() });
    Spot {
        label: e.label.clone(),
        id: e.identifier.clone(),
        kind: e.xc_type,
        traits: e.traits,
        frame,
        parent,
        focused: e.focused,
        secure,
        value,
        over,
    }
}

/// Why there was no reading, in a fixed word
pub fn reason(e: &AxError) -> &'static str {
    match e {
        AxError::Timeout(_) => "timeout",
        AxError::Closed | AxError::Io(_) => "closed",
        AxError::Archive(_) => "archive",
        AxError::Protocol(_) => "refused",
    }
}

/// Whether the phone gave no usable answer, so another connection could help
pub fn lost(e: &AxError) -> bool {
    matches!(e, AxError::Closed | AxError::Io(_))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::archive::{self, Obj};
    use crate::dtx;
    use crate::session::request;
    use crate::tree;
    use plist::{Dictionary, Uid, Value};
    use std::sync::{Arc, Mutex};
    use tokio::io::AsyncWriteExt;

    const APP: i64 = 10;
    const BOARD: i64 = 20;
    const KEYS: i64 = 30;
    const WEB: i64 = 40;

    /// One element of the made-up phone
    #[derive(Clone, Default)]
    struct Thing {
        pid: i64,
        id: u64,
        under: u64,
        label: &'static str,
        name: &'static str,
        kind: i64,
        traits: u64,
        frame: Option<Frame>,
        value: &'static str,
        placeholder: &'static str,
        /// Listed by its parent, and then refused
        refused: bool,
    }
    fn thing(id: u64, under: u64, label: &'static str, kind: i64, frame: Frame) -> Thing {
        Thing { pid: APP, id, under, label, kind, frame: Some(frame), ..Thing::default() }
    }
    fn app() -> Thing {
        thing(1, 0, "Shop", 2, (0.0, 0.0, 400.0, 800.0))
    }
    fn board() -> Vec<Thing> {
        vec![
            Thing { pid: BOARD, ..thing(500, 0, "", 2, (0.0, 0.0, 400.0, 800.0)) },
            Thing { pid: BOARD, ..thing(501, 500, "", 4, (0.0, 0.0, 400.0, 50.0)) },
            Thing { pid: BOARD, traits: trait_bit::STATUS_BAR, ..thing(502, 501, "09:41", 48, (20.0, 10.0, 60.0, 20.0)) },
        ]
    }

    fn uid(i: usize) -> Value {
        Value::Uid(Uid::new(i as u64))
    }
    struct Pack(Vec<Value>);
    impl Pack {
        fn add(&mut self, v: Value) -> usize {
            self.0.push(v);
            self.0.len() - 1
        }
        fn object(&mut self, class: &str, fields: Vec<(&str, Value)>) -> usize {
            let named = Dictionary::from_iter([("$classname".to_owned(), Value::String(class.into()))]);
            let class = self.add(Value::Dictionary(named));
            let mut d = Dictionary::from_iter(fields.into_iter().map(|(k, v)| (k.to_owned(), v)));
            d.insert("$class".into(), uid(class));
            self.add(Value::Dictionary(d))
        }
        fn element(&mut self, pid: i64, id: u64, is_app: bool) -> usize {
            self.object("AXPTranslationObject", vec![
                ("pid", Value::Integer(pid.into())),
                ("objectID", Value::Integer(id.into())),
                ("isApplicationElement", Value::Boolean(is_app)),
            ])
        }
        fn answer(mut self, kind: i64, about: Option<usize>, error: i64, result: usize) -> Vec<u8> {
            let mut fields = vec![
                ("associatedRequestType", Value::Integer(kind.into())),
                ("notification", Value::Integer(0.into())),
                ("error", Value::Integer(error.into())),
                ("resultData", uid(result)),
            ];
            if let Some(about) = about {
                fields.push(("associatedTranslationObject", uid(about)));
            }
            let root = self.object("AXPTranslatorResponse", fields);
            let mut d = Dictionary::new();
            d.insert("$archiver".into(), Value::String("NSKeyedArchiver".into()));
            d.insert("$version".into(), Value::Integer(100_000.into()));
            d.insert("$top".into(), Value::Dictionary(Dictionary::from_iter([("root".to_owned(), uid(root))])));
            d.insert("$objects".into(), Value::Array(self.0));
            let mut out = Vec::new();
            Value::Dictionary(d).to_writer_binary(&mut out).unwrap();
            out
        }
    }
    fn described(things: &[Thing], o: ObjectRef, asked: &[i64]) -> Vec<u8> {
        let mut p = Pack(vec![Value::String("$null".into())]);
        let about = p.element(o.pid, o.id, o.is_app);
        let Some(t) = things.iter().find(|t| (t.pid, t.id) == (o.pid, o.id) && !t.refused) else {
            return p.answer(request::ATTRIBUTES, Some(about), -25212, 0);
        };
        let mut entries: Vec<(i128, usize)> = Vec::new();
        for (key, text) in [(attr::LABEL, t.label), (attr::IDENTIFIER, t.name), (attr::VALUE, t.value), (attr::PLACEHOLDER, t.placeholder)] {
            if !text.is_empty() {
                entries.push((key, p.add(Value::String(text.into()))));
            }
        }
        entries.push((attr::AUTOMATION_TYPE, p.add(Value::Integer(t.kind.into()))));
        entries.push((attr::TRAITS, p.add(Value::Integer(t.traits.into()))));
        if let Some((x, y, w, h)) = t.frame {
            let text = p.add(Value::String(format!("{{{{{x}, {y}}}, {{{w}, {h}}}}}")));
            entries.push((attr::FRAME, p.object("NSValue", vec![("NS.special", Value::Integer(3.into())), ("NS.rectval", uid(text))])));
        }
        let kids: Vec<Value> = things.iter().filter(|k| k.under == t.id).map(|k| uid(p.element(k.pid, k.id, false))).collect();
        if !kids.is_empty() {
            entries.push((attr::CHILDREN, p.object("NSArray", vec![("NS.objects", Value::Array(kids))])));
        }
        entries.retain(|(key, _)| asked.contains(&(*key as i64)));
        let keys = entries.iter().map(|(k, _)| uid(p.add(Value::Integer((*k as i64).into())))).collect();
        let values = entries.iter().map(|(_, v)| uid(*v)).collect();
        let result = p.object("NSDictionary", vec![("NS.keys", Value::Array(keys)), ("NS.objects", Value::Array(values))]);
        p.answer(request::ATTRIBUTES, Some(about), 0, result)
    }

    /// A phone with these things on it. `fronts` are the processes it names as in front, the last one from then on.
    async fn phone(things: Vec<Thing>, fronts: Vec<i64>) -> Session<tokio::io::DuplexStream> {
        let (ours, theirs) = tokio::io::duplex(1 << 20);
        let asked = Arc::new(Mutex::new(0usize));
        tokio::spawn(async move {
            let (mut r, mut w) = tokio::io::split(theirs);
            let mut next = 100u32;
            while let Ok(f) = dtx::read_frame(&mut r).await {
                match f.selector().as_deref() {
                    Some("deviceAPIVersion") => {
                        let _ = w.write_all(&dtx::reply(&f, Some(Value::Integer(7u64.into())))).await;
                    }
                    Some("processDataFromHost:") => {
                        let Some(Obj::Data(inner)) = f.first_arg() else { continue };
                        let Ok(req) = archive::decode(&inner) else { continue };
                        let given = |name: &str| match req.field("parameters") {
                            Some(Obj::Dict(d)) => d.iter().find(|(k, _)| k.as_str() == Some(name)).map(|(_, v)| v.clone()),
                            _ => None,
                        };
                        let root = |pid: i64| {
                            let mut p = Pack(vec![Value::String("$null".into())]);
                            let id = things.iter().find(|t| t.pid == pid && t.under == 0).map(|t| t.id);
                            id.map(|id| p.element(pid, id, true)).map(|at| (p, at))
                        };
                        let kind = req.field("requestType").and_then(Obj::as_int).unwrap_or(0) as i64;
                        let answer = match kind {
                            request::FRONTMOST_APP => {
                                let mut n = asked.lock().unwrap();
                                let pid = fronts[(*n).min(fronts.len() - 1)];
                                *n += 1;
                                root(pid).map(|(p, at)| p.answer(kind, None, 0, at))
                            }
                            request::APP_OBJECT => {
                                let pid = given("pid").and_then(|p| p.as_int()).unwrap_or(0) as i64;
                                root(pid).map(|(p, at)| p.answer(kind, None, 0, at))
                            }
                            _ => {
                                let about = req.field("translation").and_then(tree::object_ref).unwrap();
                                let wanted: Vec<i64> = given("attributes")
                                    .and_then(|a| a.as_array().map(|a| a.iter().filter_map(Obj::as_int).map(|i| i as i64).collect()))
                                    .unwrap_or_default();
                                Some(described(&things, about, &wanted))
                            }
                        };
                        let Some(answer) = answer else { continue };
                        next += 1;
                        let said = dtx::invocation(next, "processDataFromRemoteDevice:", vec![archive::encode_data(&answer)], false);
                        if w.write_all(&said).await.is_err() {
                            return;
                        }
                    }
                    _ => {}
                }
            }
        });
        Session::connect(ours, Duration::from_secs(2)).await.unwrap()
    }
    async fn look(mut things: Vec<Thing>) -> Screen {
        things.extend(board());
        read(&phone(things, vec![APP]).await, BOARD, &mut None, Duration::from_secs(3)).await.unwrap()
    }
    fn found<'a>(spots: &'a [Spot], label: &str) -> &'a Spot {
        spots.iter().find(|s| s.label == label).unwrap_or_else(|| panic!("no {label} in {spots:?}"))
    }
    const NONE: [&str; 0] = [];

    #[tokio::test]
    async fn a_page_is_read_with_names_places_and_no_status_bar() {
        let screen = look(vec![
            app(),
            Thing { traits: 1, name: "pay", ..thing(2, 1, "שלם", 9, (20.0, 700.0, 360.0, 50.0)) },
            Thing { kind: 75, ..thing(3, 1, "", 75, (0.0, 100.0, 400.0, 60.0)) },
            thing(4, 3, "Milk", 48, (20.0, 110.0, 80.0, 20.0)),
        ])
        .await;
        let (spots, gaps) = screen.spots(&HashSet::new(), false);
        assert_eq!(gaps, NONE);
        assert_eq!(screen.pid, APP);
        let pay = found(&spots, "שלם");
        assert_eq!((pay.id.as_str(), pay.kind, pay.frame), ("pay", 9, Some((20.0, 700.0, 360.0, 50.0))));
        let milk = found(&spots, "Milk");
        assert_eq!(spots[milk.parent.unwrap()].kind, 75);
        assert!(spots.iter().all(|s| !s.over && s.label != "09:41"), "{spots:?}");
    }

    #[tokio::test]
    async fn a_reading_that_was_cut_says_so() {
        let mut many = vec![app()];
        many.extend((2..LIMIT as u64 + 20).map(|id| thing(id + 1000, 1, "Row", 48, (0.0, 0.0, 10.0, 10.0))));
        assert_eq!(look(many).await.spots(&HashSet::new(), false).1, ["too-many"]);
        let refused = Thing { refused: true, ..thing(3, 1, "Pay", 9, (0.0, 0.0, 10.0, 10.0)) };
        let screen = look(vec![app(), thing(2, 1, "Milk", 48, (0.0, 0.0, 10.0, 10.0)), refused]).await;
        assert_eq!(screen.spots(&HashSet::new(), false).1, ["unreadable"]);
        assert_eq!(look(vec![app()]).await.spots(&HashSet::new(), false).1, ["empty"]);
    }

    #[tokio::test]
    async fn another_app_that_came_to_the_front_is_noticed() {
        let mut things = vec![app(), thing(2, 1, "Milk", 48, (0.0, 0.0, 10.0, 10.0))];
        things.push(Thing { pid: 11, ..thing(90, 0, "Bank", 2, (0.0, 0.0, 400.0, 800.0)) });
        things.extend(board());
        let screen = read(&phone(things, vec![APP, 11]).await, BOARD, &mut None, Duration::from_secs(3)).await.unwrap();
        assert_eq!((screen.pid, screen.spots(&HashSet::new(), false).1), (APP, vec!["switched"]));
    }

    #[tokio::test]
    async fn keys_count_from_the_view_that_hosts_them() {
        let host = |id, under| Thing { traits: trait_bit::REMOTE_HOST, ..thing(id, under, "", 1, (0.0, 500.0, 400.0, 300.0)) };
        let key = |under| Thing { pid: KEYS, traits: trait_bit::KEYBOARD_KEY, ..thing(60, under, "return", 48, (300.0, 240.0, 90.0, 40.0)) };
        // Under the host, and right after it
        for under in [50, 1] {
            let (spots, gaps) = look(vec![app(), host(50, 1), key(under)]).await.spots(&HashSet::new(), false);
            assert_eq!((found(&spots, "return").frame, gaps.len()), (Some((300.0, 740.0, 90.0, 40.0)), 0), "{under}");
        }
        // Without a host, or bigger than it, nobody knows where the key is.
        let big = Thing { frame: Some((0.0, 0.0, 900.0, 40.0)), ..key(50) };
        for things in [vec![app(), key(1)], vec![app(), host(50, 1), big]] {
            let (spots, gaps) = look(things).await.spots(&HashSet::new(), false);
            assert_eq!((found(&spots, "return").frame, gaps), (None, vec!["unplaced-app"]));
        }
        // One process in two views: the second element could be in either.
        let two = vec![app(), host(50, 1), key(1), Thing { frame: Some((0.0, 100.0, 400.0, 300.0)), ..host(51, 1) },
            Thing { id: 61, label: "Pay", ..key(1) }];
        let (spots, gaps) = look(two).await.spots(&HashSet::new(), false);
        assert_eq!((found(&spots, "Pay").frame, gaps), (None, vec!["unplaced-app"]));
    }

    #[tokio::test]
    async fn a_web_page_is_on_the_screen_already() {
        let link = Thing { pid: WEB, traits: trait_bit::LINK, ..thing(70, 1, "Buy now", 42, (20.0, 300.0, 100.0, 30.0)) };
        let screen = look(vec![app(), link]).await;
        assert_eq!(screen.strangers(), HashSet::from([WEB]));
        let (spots, gaps) = screen.spots(&HashSet::from([WEB]), false);
        assert_eq!((found(&spots, "Buy now").frame, gaps.len()), (Some((20.0, 300.0, 100.0, 30.0)), 0));
        assert_eq!(screen.spots(&HashSet::new(), false).1, ["unplaced-app"]);
    }

    #[tokio::test]
    async fn a_widget_has_no_place_and_leaves_the_home_screen_readable() {
        let mut things = board();
        things.push(Thing { pid: BOARD, ..thing(510, 500, "Clock", 44, (20.0, 100.0, 60.0, 60.0)) });
        things.push(Thing { pid: 77, ..thing(80, 500, "Play", 9, (5.0, 5.0, 30.0, 30.0)) });
        let screen = read(&phone(things, vec![BOARD]).await, BOARD, &mut None, Duration::from_secs(3)).await.unwrap();
        assert!(screen.over.is_empty() && screen.home(BOARD) && !screen.home(APP));
        let (spots, gaps) = screen.spots(&HashSet::new(), true);
        assert_eq!((found(&spots, "Play").frame, found(&spots, "Clock").frame.is_some(), gaps.len()), (None, true, 0));
        assert_eq!(screen.spots(&HashSet::new(), false).1, ["unplaced-app"]);
    }

    #[tokio::test]
    async fn a_question_of_the_system_is_not_the_home_screen() {
        let mut things = board();
        things.push(Thing { pid: BOARD, ..thing(530, 500, "Cancel", 9, (60.0, 440.0, 280.0, 60.0)) });
        let screen = read(&phone(things, vec![BOARD]).await, BOARD, &mut None, Duration::from_secs(3)).await.unwrap();
        assert!(!screen.home(BOARD));
    }

    #[tokio::test]
    async fn a_field_without_a_name_or_place_is_a_gap() {
        for (kind, traits) in [(50, 0), (49, 0), (1, trait_bit::SECURE)] {
            let lost = Thing { frame: None, traits, ..thing(3, 1, "", kind, (0.0, 0.0, 0.0, 0.0)) };
            let screen = look(vec![app(), thing(2, 1, "Milk", 48, (0.0, 0.0, 10.0, 10.0)), lost]).await;
            assert_eq!(screen.spots(&HashSet::new(), false).1, ["unplaced-app"], "{kind}");
        }
    }

    #[test]
    fn an_empty_order_does_not_hide_the_children() {
        let child = Obj::Object {
            class: "AXPTranslationObject".into(),
            fields: vec![("pid".into(), Obj::Int(APP.into())), ("objectID".into(), Obj::Int(2))],
        };
        let list = |of| Obj::Array(of);
        let attrs = Obj::Dict(vec![(Obj::Int(attr::NAVIGATION_ORDER), list(vec![])), (Obj::Int(attr::CHILDREN), list(vec![child]))]);
        assert_eq!(tree::element(None, &attrs, None, 0).1.len(), 1);
    }

    #[tokio::test]
    async fn an_alert_of_the_system_lies_over_the_app() {
        let alert = |frame| {
            vec![app(), thing(2, 1, "Milk", 48, (0.0, 0.0, 10.0, 10.0)),
                Thing { pid: BOARD, ..thing(520, 500, "", 7, (60.0, 300.0, 280.0, 200.0)) },
                Thing { pid: BOARD, traits: 1, frame, ..thing(521, 520, "Allow Paste", 9, (0.0, 0.0, 0.0, 0.0)) }]
        };
        let (spots, gaps) = look(alert(Some((60.0, 440.0, 280.0, 60.0)))).await.spots(&HashSet::new(), false);
        let allow = found(&spots, "Allow Paste");
        assert!(allow.over && gaps.is_empty() && !found(&spots, "Milk").over, "{gaps:?}");
        assert_eq!(spots[allow.parent.unwrap()].kind, 7);
        assert_eq!(look(alert(None)).await.spots(&HashSet::new(), false).1, ["unplaced-over"]);
    }

    #[tokio::test]
    async fn fields_say_what_was_typed_and_never_a_password() {
        let field = |id, kind, value, placeholder| Thing { value, placeholder, ..thing(id, 1, "", kind, (0.0, 0.0, 10.0, 10.0)) };
        let secret = |id, kind, traits| Thing { traits, ..field(id, kind, "hunter2", "") };
        let screen = look(vec![app(), field(2, 52, "Hi Dad", "Message"), field(3, 49, "Message", "Message"),
            secret(4, 50, 0), secret(5, 49, trait_bit::SECURE), secret(6, 9, 0)])
        .await;
        let (spots, _) = screen.spots(&HashSet::new(), false);
        let values: Vec<_> = spots[1..].iter().map(|s| (s.value.as_deref(), s.secure)).collect();
        assert_eq!(values, [(Some("Hi Dad"), false), (Some(""), false), (None, true), (None, true), (None, false)]);
        assert!(!format!("{spots:?}").contains("hunter2"));
    }
}
