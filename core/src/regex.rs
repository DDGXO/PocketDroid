// Some texts follow Android (Apache-2.0), see NOTICE
//! Backtracking regular expressions over UTF-16 with ICU/Java syntax.
//! The backtrack stack is explicit, so no pattern can overflow the host stack.
use crate::uchar::{self, kind as ctype, lower, upper};
use std::rc::Rc;

#[derive(Clone, Debug)]
enum Cs {
    Range(u32, u32),
    Prop(u32), // bitmask of ctype values
    Fun(fn(u32) -> bool),
    Not(Box<Cs>),
    Any(Vec<Cs>),
    Both(Box<Cs>, Box<Cs>),
}
impl Cs {
    fn has(&self, c: u32) -> bool {
        match self {
            Cs::Range(a, b) => c >= *a && c <= *b,
            Cs::Prop(m) => m >> ctype(c) & 1 != 0,
            Cs::Fun(f) => f(c),
            Cs::Not(x) => !x.has(c),
            Cs::Any(v) => v.iter().any(|x| x.has(c)),
            Cs::Both(a, b) => a.has(c) && b.has(c),
        }
    }
}
#[derive(Debug)]
struct Set { cs: Cs, ascii: [u32; 8], icase: bool }
impl Set {
    fn new(cs: Cs, icase: bool) -> Set {
        let mut s = Set { cs, ascii: [0; 8], icase };
        for c in 0..256 { if s.slow(c) { s.ascii[c as usize / 32] |= 1 << (c % 32); } }
        s
    }
    fn slow(&self, c: u32) -> bool { self.cs.has(c) || (self.icase && (self.cs.has(lower(c)) || self.cs.has(upper(c)))) }
    #[inline]
    fn has(&self, c: u32) -> bool { if c < 256 { self.ascii[c as usize / 32] >> (c % 32) & 1 != 0 } else { self.slow(c) } }
}
fn fold(c: u32) -> u32 { if c < 128 { if (65..=90).contains(&c) { c + 32 } else { c } } else { lower(upper(c)) } }

#[derive(Clone, Debug)]
enum One { Ch(u32), ChI(u32), Any, AnyNl, Set(Rc<Set>) }
impl One {
    #[inline]
    fn ok(&self, c: u32) -> bool {
        match self {
            One::Ch(x) => *x == c,
            One::ChI(x) => fold(c) == *x,
            One::Any => !matches!(c, 10 | 13 | 0x85 | 0x2028 | 0x2029),
            One::AnyNl => true,
            One::Set(s) => s.has(c),
        }
    }
}
#[derive(Clone, Debug)]
enum I {
    One(One),
    Run(One, u32, u32, u8), // min, max, 0 greedy 1 lazy 2 possessive
    Split(usize, usize),
    Jmp(usize),
    Save(usize),
    Bol(bool), Eol(bool), // multiline
    WordB(bool), Start, End, EndZ, Last,
    Back(usize, bool),
    Look(bool, bool, usize, usize, usize), // behind, negative, continue at; the least and the most it can be long, if behind
    LookEnd,
    Atom(usize),
    AtomEnd,
    RepInit(usize),
    Rep(usize, u32, u32, usize, usize, u8), // slot, min, max, body, exit, kind
    Match,
}
#[derive(Clone, Debug)]
enum N {
    Empty, One(One), Cat(Vec<N>), Alt(Vec<N>), Group(usize, Box<N>), Rep(Box<N>, u32, u32, u8),
    Look(bool, bool, Box<N>), Atom(Box<N>), Back(usize, bool), Ins(I),
}
pub struct Regex { prog: Vec<I>, pub groups: usize, pub names: Vec<(String, usize)>, reps: usize, first: Option<Rc<Set>> }

pub const F_LINES: u32 = 1;
pub const F_ICASE: u32 = 2;
pub const F_COMMENTS: u32 = 4;
pub const F_MULTI: u32 = 8;
pub const F_DOTALL: u32 = 32;

struct P<'a> { s: &'a [u32], i: usize, fl: u32, groups: usize, names: Vec<(String, usize)> }
type R<T> = Result<T, (String, i32)>;
// What a pattern can have wrong, in the words of Android (PatternNative.cpp)
const SYNTAX: &str = "Syntax error in regexp pattern";
const ESCAPE: &str = "Unrecognized backslash escape sequence in pattern";
const PAREN: &str = "Incorrectly nested parentheses in regexp pattern";
const PROPERTY: &str = "Incorrect Unicode property";
const INTERVAL: &str = "Error in {min,max} interval";
const MAX_MIN: &str = "In {min,max}, max is less than min";
const FLAG: &str = "Invalid value for match mode flags";
const BRACKET: &str = "Missing closing bracket in character class";
const RANGE: &str = "In a character range [x-y], x is greater than y";
const GROUP_NAME: &str = "U_REGEX_INVALID_CAPTURE_GROUP_NAME"; // it has no words for this one
fn mask(v: &[u8]) -> Cs { Cs::Prop(v.iter().fold(0, |m, b| m | 1 << b)) }
fn word() -> Cs { Cs::Fun(|c| c == 95 || (c < 128 && (c as u8 as char).is_ascii_alphanumeric()) || (c >= 128 && matches!(ctype(c), 1..=6 | 8 | 9 | 10 | 23))) }
fn space() -> Cs { Cs::Fun(|c| matches!(c, 9..=13 | 32 | 0x85) || (c >= 128 && matches!(ctype(c), 12..=14))) }

impl<'a> P<'a> {
    fn e<T>(&self, m: &str) -> R<T> { Err((m.to_string(), self.i as i32)) }
    fn peek(&self) -> Option<u32> { self.s.get(self.i).copied() }
    fn is(&self, t: &str) -> bool { t.chars().enumerate().all(|(k, c)| self.s.get(self.i + k) == Some(&(c as u32))) }
    fn eat(&mut self, t: &str) -> bool { if self.is(t) { self.i += t.chars().count(); true } else { false } }
    fn skip_ws(&mut self) {
        if self.fl & F_COMMENTS == 0 { return; }
        while let Some(c) = self.peek() {
            if matches!(c, 9..=13 | 32) { self.i += 1; }
            else if c == 35 { while let Some(c) = self.peek() { self.i += 1; if c == 10 { break; } } }
            else { break; }
        }
    }
    fn alt(&mut self) -> R<N> {
        let fl = self.fl;
        let mut v = vec![self.cat()?];
        while self.eat("|") { v.push(self.cat()?); }
        self.fl = fl;
        Ok(if v.len() == 1 { v.pop().unwrap() } else { N::Alt(v) })
    }
    fn cat(&mut self) -> R<N> {
        let mut v = Vec::new();
        loop {
            self.skip_ws();
            match self.peek() { None => break, Some(c) if c == '|' as u32 || c == ')' as u32 => break, _ => {} }
            if self.eat("\\Q") {
                while self.i < self.s.len() && !self.is("\\E") { let c = self.s[self.i]; self.i += 1; v.push(N::One(self.lit(c))); }
                self.eat("\\E");
                // a quantifier applies to the last quoted character
                if let Some(l) = v.pop() { v.push(self.quant(l)?); }
                continue;
            }
            if self.eat("\\E") { continue; }
            let a = self.atom()?;
            v.push(self.quant(a)?);
        }
        Ok(match v.len() { 0 => N::Empty, 1 => v.pop().unwrap(), _ => N::Cat(v) })
    }
    fn lit(&self, c: u32) -> One { if self.fl & F_ICASE != 0 { let f = fold(c); if f != c || upper(c) != c || lower(c) != c { return One::ChI(f); } } One::Ch(c) }
    fn num(&mut self) -> Option<u32> { let s = self.i; let mut n = 0u32; while let Some(c) = self.peek() { if (48..58).contains(&c) { n = n.saturating_mul(10).saturating_add(c - 48); self.i += 1 } else { break } } if self.i > s { Some(n) } else { None } }
    fn quant(&mut self, mut a: N) -> R<N> {
        loop {
            self.skip_ws();
            let (lo, hi) = match self.peek().and_then(char::from_u32) {
                Some('*') => { self.i += 1; (0, u32::MAX) }
                Some('+') => { self.i += 1; (1, u32::MAX) }
                Some('?') => { self.i += 1; (0, 1) }
                Some('{') => {
                    self.i += 1;
                    let lo = match self.num() { Some(n) => n, None => return self.e(INTERVAL) };
                    let hi = if self.eat(",") { self.num().unwrap_or(u32::MAX) } else { lo };
                    if !self.eat("}") { return self.e(INTERVAL); }
                    if hi < lo { return self.e(MAX_MIN); }
                    (lo, hi)
                }
                _ => return Ok(a),
            };
            let k = if self.eat("?") { 1 } else if self.eat("+") { 2 } else { 0 };
            a = N::Rep(Box::new(a), lo, hi, k);
        }
    }
    fn atom(&mut self) -> R<N> {
        let c = self.peek().unwrap();
        self.i += 1;
        let m = self.fl & F_MULTI != 0;
        Ok(match char::from_u32(c).unwrap_or(' ') {
            '.' => N::One(if self.fl & F_DOTALL != 0 { One::AnyNl } else if self.fl & F_LINES != 0 { One::Set(Rc::new(Set::new(Cs::Not(Box::new(Cs::Range(10, 10))), false))) } else { One::Any }),
            '^' => N::Ins(I::Bol(m)),
            '$' => N::Ins(I::Eol(m)),
            '[' => { let s = self.class()?; N::One(One::Set(Rc::new(Set::new(s, self.fl & F_ICASE != 0)))) }
            '(' => return self.group(),
            '\\' => return self.escape(),
            '*' | '+' | '?' => { self.i -= 1; return self.e(SYNTAX); }
            _ => N::One(self.lit(c)),
        })
    }
    fn group(&mut self) -> R<N> {
        let fl = self.fl;
        let r;
        if self.eat("?") {
            if self.eat(":") { r = self.alt()?; }
            else if self.eat("=") { r = N::Look(false, false, Box::new(self.alt()?)); }
            else if self.eat("!") { r = N::Look(false, true, Box::new(self.alt()?)); }
            else if self.eat(">") { r = N::Atom(Box::new(self.alt()?)); }
            else if self.eat("<=") { r = N::Look(true, false, Box::new(self.alt()?)); }
            else if self.eat("<!") { r = N::Look(true, true, Box::new(self.alt()?)); }
            else if self.eat("#") { while let Some(c) = self.peek() { if c == 41 { break } self.i += 1; } r = N::Empty; }
            else if self.eat("<") || self.eat("P<") {
                let mut n = String::new();
                while let Some(c) = self.peek() { self.i += 1; if c == '>' as u32 { break; } n.push(char::from_u32(c).unwrap_or('?')); }
                self.groups += 1;
                let g = self.groups;
                self.names.push((n, g));
                r = N::Group(g, Box::new(self.alt()?));
            } else {
                let (mut on, mut first) = (true, true);
                let mut f = self.fl;
                loop {
                    let c = match self.peek() { Some(c) => char::from_u32(c).unwrap_or(' '), None => ' ' };
                    self.i += 1;
                    let b = match c { 'i' => F_ICASE, 'm' => F_MULTI, 's' => F_DOTALL, 'x' => F_COMMENTS, 'd' => F_LINES, 'u' | 'w' | 'U' => 0, '-' => { on = false; 0 }
                        ')' => { self.fl = f; return Ok(N::Empty); }
                        ':' => { self.fl = f; let r = self.alt()?; self.fl = fl; if !self.eat(")") { return self.e(PAREN); } return Ok(r); }
                        _ => return self.e(if first { SYNTAX } else { FLAG }) };
                    first = false;
                    if on { f |= b } else { f &= !b }
                }
            }
        } else {
            self.groups += 1;
            let g = self.groups;
            r = N::Group(g, Box::new(self.alt()?));
        }
        self.fl = fl;
        if !self.eat(")") { return self.e(PAREN); }
        Ok(r)
    }
    fn hex(&mut self, n: usize) -> R<u32> {
        let mut v = 0;
        for _ in 0..n { match self.peek().and_then(char::from_u32).and_then(|c| c.to_digit(16)) { Some(d) => { v = v * 16 + d; self.i += 1; } None => return self.e(ESCAPE) } }
        Ok(v)
    }
    /// Escapes that stand for one character; None if it is something else.
    fn esc_char(&mut self, c: char) -> R<Option<u32>> {
        Ok(Some(match c {
            't' => 9, 'n' => 10, 'r' => 13, 'f' => 12, 'a' => 7, 'e' => 27,
            'x' => { if self.eat("{") { let mut v = 0; while let Some(d) = self.peek().and_then(char::from_u32).and_then(|c| c.to_digit(16)) { v = v * 16 + d; self.i += 1; } self.eat("}"); v } else { self.hex(2)? } }
            'u' => { let h = self.hex(4)?; if (0xd800..0xdc00).contains(&h) && self.is("\\u") { let s = self.i; self.i += 2; let l = self.hex(4)?; if (0xdc00..0xe000).contains(&l) { 0x10000 + ((h - 0xd800) << 10) + (l - 0xdc00) } else { self.i = s; h } } else { h } }
            'U' => self.hex(8)?,
            'c' => { let c = self.peek().unwrap_or(0); self.i += 1; c ^ 64 }
            '0' => { let mut v = 0; for _ in 0..3 { match self.peek() { Some(c) if (48..56).contains(&c) && v * 8 + c - 48 < 256 => { v = v * 8 + c - 48; self.i += 1; } _ => break } } v }
            c if !c.is_ascii_alphanumeric() => c as u32,
            _ => return Ok(None),
        }))
    }
    fn esc_set(&mut self, c: char) -> R<Option<Cs>> {
        let not = |c: Cs| Cs::Not(Box::new(c));
        Ok(Some(match c {
            'd' => mask(&[9]), 'D' => not(mask(&[9])),
            'w' => word(), 'W' => not(word()),
            's' => space(), 'S' => not(space()),
            'h' => Cs::Fun(|c| c == 9 || ctype(c) == 12), 'H' => not(Cs::Fun(|c| c == 9 || ctype(c) == 12)),
            'v' => Cs::Fun(|c| matches!(c, 10..=13 | 0x85 | 0x2028 | 0x2029)), 'V' => not(Cs::Fun(|c| matches!(c, 10..=13 | 0x85 | 0x2028 | 0x2029))),
            'p' | 'P' => {
                let mut n = String::new();
                if self.eat("{") { while let Some(c) = self.peek() { self.i += 1; if c == '}' as u32 { break; } n.push(char::from_u32(c).unwrap_or('?')); } }
                else { n.push(self.peek().and_then(char::from_u32).unwrap_or('?')); self.i += 1; }
                let (inv, n) = if let Some(r) = n.strip_prefix('^') { (true, r.to_string()) } else { (false, n) };
                let s = match prop(&n) { Some(s) => s, None => return self.e(PROPERTY) };
                if (c == 'P') != inv { not(s) } else { s }
            }
            _ => return Ok(None),
        }))
    }
    fn escape(&mut self) -> R<N> {
        let c = match self.peek() { Some(c) => char::from_u32(c).unwrap_or(' '), None => return self.e(ESCAPE) };
        self.i += 1;
        if let Some(s) = self.esc_set(c)? { return Ok(N::One(One::Set(Rc::new(Set::new(s, false))))); }
        Ok(match c {
            'b' => N::Ins(I::WordB(true)), 'B' => N::Ins(I::WordB(false)),
            'A' => N::Ins(I::Start), 'z' => N::Ins(I::End), 'Z' => N::Ins(I::EndZ), 'G' => N::Ins(I::Last),
            'R' => N::Alt(vec![N::Cat(vec![N::One(One::Ch(13)), N::One(One::Ch(10))]), N::One(One::Set(Rc::new(Set::new(Cs::Fun(|c| matches!(c, 10..=13 | 0x85 | 0x2028 | 0x2029)), false))))]),
            'X' => N::Cat(vec![N::One(One::AnyNl), N::Rep(Box::new(N::One(One::Set(Rc::new(Set::new(mask(&[6, 7, 8]), false))))), 0, u32::MAX, 0)]),
            '1'..='9' => {
                self.i -= 1;
                let mut n = self.peek().unwrap() - 48;
                self.i += 1;
                while let Some(c) = self.peek() { if (48..58).contains(&c) && (n * 10 + c - 48) as usize <= self.groups { n = n * 10 + c - 48; self.i += 1; } else { break; } }
                N::Back(n as usize, self.fl & F_ICASE != 0)
            }
            'k' => {
                self.eat("<");
                let mut n = String::new();
                while let Some(c) = self.peek() { self.i += 1; if c == '>' as u32 { break; } n.push(char::from_u32(c).unwrap_or('?')); }
                match self.names.iter().find(|x| x.0 == n) { Some(x) => N::Back(x.1, self.fl & F_ICASE != 0), None => return self.e(GROUP_NAME) }
            }
            c => match self.esc_char(c)? { Some(x) => N::One(self.lit(x)), None => { self.i -= 1; return self.e(ESCAPE); } },
        })
    }
    fn class(&mut self) -> R<Cs> {
        let neg = self.eat("^");
        let mut v: Vec<Cs> = Vec::new();
        let mut left: Option<Cs> = None;
        let mut first = true;
        loop {
            let c = match self.peek() { Some(c) => c, None => return self.e(BRACKET) };
            let ch = char::from_u32(c).unwrap_or(' ');
            if ch == ']' && !first { self.i += 1; break; }
            if ch == ']' && first && self.s.get(self.i + 1..).map_or(true, |r| !r.contains(&93)) { self.i += 1; break; }
            first = false;
            if self.eat("&&") {
                let l = Cs::Any(std::mem::take(&mut v));
                left = Some(match left { Some(x) => Cs::Both(Box::new(x), Box::new(l)), None => l });
                continue;
            }
            if self.is("[:") {
                let s = self.i; self.i += 2;
                let inv = self.eat("^");
                let mut n = String::new();
                while let Some(c) = self.peek() { if c == 58 { break; } n.push(char::from_u32(c).unwrap_or('?')); self.i += 1; }
                if self.eat(":]") { if let Some(p) = prop(&n) { v.push(if inv { Cs::Not(Box::new(p)) } else { p }); continue; } }
                self.i = s;
            }
            self.i += 1;
            if ch == '[' { v.push(self.class()?); continue; }
            if self.fl & F_COMMENTS != 0 && matches!(c, 9..=13 | 32) { continue; }
            let mut lo = c;
            if ch == '\\' {
                let e = match self.peek() { Some(c) => char::from_u32(c).unwrap_or(' '), None => return self.e(BRACKET) };
                self.i += 1;
                if e == 'Q' { while self.i < self.s.len() && !self.is("\\E") { let c = self.s[self.i]; v.push(Cs::Range(c, c)); self.i += 1; } self.eat("\\E"); continue; }
                if e == 'E' { continue; }
                if let Some(s) = self.esc_set(e)? { v.push(s); continue; }
                lo = match self.esc_char(e)? { Some(x) => x, None if e == 'b' => 8, None => return self.e(ESCAPE) };
            }
            if self.is("-") && self.s.get(self.i + 1).map_or(false, |c| *c != 93 && *c != 91) {
                self.i += 1;
                let mut hi = self.s[self.i];
                self.i += 1;
                if hi == 92 {
                    let e = self.peek().and_then(char::from_u32).unwrap_or(' ');
                    self.i += 1;
                    if let Some(s) = self.esc_set(e)? { v.push(Cs::Range(lo, lo)); v.push(Cs::Range(45, 45)); v.push(s); continue; }
                    hi = self.esc_char(e)?.unwrap_or(e as u32);
                }
                if hi < lo { return self.e(RANGE); }
                v.push(Cs::Range(lo, hi));
            } else { v.push(Cs::Range(lo, lo)); }
        }
        let l = Cs::Any(v);
        let r = match left { Some(x) => Cs::Both(Box::new(x), Box::new(l)), None => l };
        Ok(if neg { Cs::Not(Box::new(r)) } else { r })
    }
}
/// Blocks of Unicode, by names without signs between the words
fn block(n: &str) -> Option<Cs> {
    const B: &[(&str, u32, u32)] = &[("basiclatin", 0, 0x7f), ("latin1supplement", 0x80, 0xff), ("latinextendeda", 0x100, 0x17f), ("latinextendedb", 0x180, 0x24f), ("ipaextensions", 0x250, 0x2af), ("spacingmodifierletters", 0x2b0, 0x2ff), ("combiningdiacriticalmarks", 0x300, 0x36f),
        ("greek", 0x370, 0x3ff), ("greekandcoptic", 0x370, 0x3ff), ("cyrillic", 0x400, 0x4ff), ("cyrillicsupplement", 0x500, 0x52f), ("armenian", 0x530, 0x58f), ("hebrew", 0x590, 0x5ff), ("arabic", 0x600, 0x6ff), ("syriac", 0x700, 0x74f), ("arabicsupplement", 0x750, 0x77f), ("thaana", 0x780, 0x7bf),
        ("arabicextendeda", 0x8a0, 0x8ff), ("devanagari", 0x900, 0x97f), ("bengali", 0x980, 0x9ff), ("gurmukhi", 0xa00, 0xa7f), ("gujarati", 0xa80, 0xaff), ("oriya", 0xb00, 0xb7f), ("tamil", 0xb80, 0xbff), ("telugu", 0xc00, 0xc7f), ("kannada", 0xc80, 0xcff), ("malayalam", 0xd00, 0xd7f), ("sinhala", 0xd80, 0xdff),
        ("thai", 0xe00, 0xe7f), ("lao", 0xe80, 0xeff), ("tibetan", 0xf00, 0xfff), ("myanmar", 0x1000, 0x109f), ("georgian", 0x10a0, 0x10ff), ("hanguljamo", 0x1100, 0x11ff), ("ethiopic", 0x1200, 0x137f), ("khmer", 0x1780, 0x17ff), ("mongolian", 0x1800, 0x18af), ("latinextendedadditional", 0x1e00, 0x1eff), ("greekextended", 0x1f00, 0x1fff),
        ("generalpunctuation", 0x2000, 0x206f), ("superscriptsandsubscripts", 0x2070, 0x209f), ("currencysymbols", 0x20a0, 0x20cf), ("combiningmarksforsymbols", 0x20d0, 0x20ff), ("letterlikesymbols", 0x2100, 0x214f), ("numberforms", 0x2150, 0x218f), ("arrows", 0x2190, 0x21ff), ("mathematicaloperators", 0x2200, 0x22ff),
        ("miscellaneoustechnical", 0x2300, 0x23ff), ("enclosedalphanumerics", 0x2460, 0x24ff), ("boxdrawing", 0x2500, 0x257f), ("blockelements", 0x2580, 0x259f), ("geometricshapes", 0x25a0, 0x25ff), ("miscellaneoussymbols", 0x2600, 0x26ff), ("dingbats", 0x2700, 0x27bf), ("braillepatterns", 0x2800, 0x28ff),
        ("cjkradicalssupplement", 0x2e80, 0x2eff), ("kangxiradicals", 0x2f00, 0x2fdf), ("cjksymbolsandpunctuation", 0x3000, 0x303f), ("hiragana", 0x3040, 0x309f), ("katakana", 0x30a0, 0x30ff), ("bopomofo", 0x3100, 0x312f), ("hangulcompatibilityjamo", 0x3130, 0x318f), ("kanbun", 0x3190, 0x319f), ("bopomofoextended", 0x31a0, 0x31bf),
        ("katakanaphoneticextensions", 0x31f0, 0x31ff), ("enclosedcjklettersandmonths", 0x3200, 0x32ff), ("cjkcompatibility", 0x3300, 0x33ff), ("cjkunifiedideographsextensiona", 0x3400, 0x4dbf), ("cjkunifiedideographs", 0x4e00, 0x9fff), ("yisyllables", 0xa000, 0xa48f), ("hangulsyllables", 0xac00, 0xd7af), ("privateusearea", 0xe000, 0xf8ff),
        ("cjkcompatibilityideographs", 0xf900, 0xfaff), ("alphabeticpresentationforms", 0xfb00, 0xfb4f), ("arabicpresentationformsa", 0xfb50, 0xfdff), ("variationselectors", 0xfe00, 0xfe0f), ("cjkcompatibilityforms", 0xfe30, 0xfe4f), ("smallformvariants", 0xfe50, 0xfe6f), ("arabicpresentationformsb", 0xfe70, 0xfeff),
        ("halfwidthandfullwidthforms", 0xff00, 0xffef), ("specials", 0xfff0, 0xffff), ("miscellaneoussymbolsandpictographs", 0x1f300, 0x1f5ff), ("emoticons", 0x1f600, 0x1f64f), ("transportandmapsymbols", 0x1f680, 0x1f6ff), ("supplementalsymbolsandpictographs", 0x1f900, 0x1f9ff), ("cjkunifiedideographsextensionb", 0x20000, 0x2a6df)];
    let n = n.strip_prefix("In").or_else(|| n.strip_prefix("blk=")).or_else(|| n.strip_prefix("block="))?;
    let n: String = n.chars().filter(|c| c.is_alphanumeric()).map(|c| c.to_ascii_lowercase()).collect();
    B.iter().find(|b| b.0 == n).map(|b| Cs::Range(b.1, b.2))
}
fn prop(n: &str) -> Option<Cs> {
    if let Some(b) = block(n) { return Some(b); }
    let n2 = n.strip_prefix("Is").or_else(|| n.strip_prefix("In")).unwrap_or(n);
    let n2 = n2.split('=').last().unwrap();
    let a = |f: fn(u32) -> bool| Some(Cs::Fun(f));
    match n2 {
        "L" | "Letter" => Some(mask(&[1, 2, 3, 4, 5])), "LC" => Some(mask(&[1, 2, 3])), "Lu" | "Uppercase_Letter" => Some(mask(&[1])), "Ll" => Some(mask(&[2])), "Lt" => Some(mask(&[3])), "Lm" => Some(mask(&[4])), "Lo" => Some(mask(&[5])),
        "M" | "Mark" => Some(mask(&[6, 7, 8])), "Mn" => Some(mask(&[6])), "Me" => Some(mask(&[7])), "Mc" => Some(mask(&[8])),
        "N" | "Number" => Some(mask(&[9, 10, 11])), "Nd" => Some(mask(&[9])), "Nl" => Some(mask(&[10])), "No" => Some(mask(&[11])),
        "P" => Some(mask(&[20, 21, 22, 23, 24, 29, 30])), "Punctuation" => Some(mask(&[20, 21, 22, 23, 24, 29, 30])), "Pd" => Some(mask(&[20])), "Ps" => Some(mask(&[21])), "Pe" => Some(mask(&[22])), "Pc" => Some(mask(&[23])), "Po" => Some(mask(&[24])), "Pi" => Some(mask(&[29])), "Pf" => Some(mask(&[30])),
        "S" | "Symbol" => Some(mask(&[25, 26, 27, 28])), "Sm" => Some(mask(&[25])), "Sc" => Some(mask(&[26])), "Sk" => Some(mask(&[27])), "So" => Some(mask(&[28])),
        "Z" => Some(mask(&[12, 13, 14])), "Zs" => Some(mask(&[12])), "Zl" => Some(mask(&[13])), "Zp" => Some(mask(&[14])),
        "C" => Some(mask(&[0, 15, 16, 18, 19])), "Cc" => Some(mask(&[15])), "Cf" => Some(mask(&[16])), "Co" => Some(mask(&[18])), "Cn" => Some(mask(&[0])), "Cs" => Some(mask(&[19])),
        "Lower" | "lower" | "Lowercase" | "javaLowerCase" => a(|c| uchar::case(c) == 1),
        "Upper" | "upper" | "Uppercase" | "javaUpperCase" => a(|c| uchar::case(c) == 2),
        "ASCII" | "BasicLatin" => Some(Cs::Range(0, 127)), "ASSIGNED" | "Any" | "ANY" => a(|_| true),
        "Alpha" | "alpha" | "Alphabetic" | "javaAlphabetic" => a(|c| uchar::is(c, uchar::ALPHABETIC)), "javaLetter" => a(|c| matches!(ctype(c), 1..=5)),
        "Digit" | "digit" | "javaDigit" => Some(mask(&[9])),
        "Alnum" | "alnum" | "javaLetterOrDigit" => a(|c| matches!(ctype(c), 1..=5 | 9)),
        "Punct" | "punct" => a(|c| if c < 128 { (c as u8).is_ascii_punctuation() } else { matches!(ctype(c), 20..=24 | 29 | 30) }),
        "Graph" | "graph" => a(|c| c > 32 && !matches!(ctype(c), 0 | 12..=15 | 19)), "Print" | "print" => a(|c| c >= 32 && !matches!(ctype(c), 0 | 13..=15 | 19)),
        "Blank" | "blank" => a(|c| c == 9 || ctype(c) == 12), "Cntrl" | "cntrl" => Some(mask(&[15])), "XDigit" | "xdigit" | "Hex_Digit" => a(|c| c < 128 && (c as u8).is_ascii_hexdigit()),
        "Space" | "space" | "White_Space" | "javaWhitespace" | "javaSpaceChar" => Some(space()),
        "Latin" | "LATIN" | "script=Latin" => a(|c| matches!(c, 65..=90 | 97..=122 | 0xaa | 0xba | 0xc0..=0x24f | 0x1e00..=0x1eff | 0x2c60..=0x2c7f | 0xa720..=0xa7ff | 0xff21..=0xff5a) && c != 0xd7 && c != 0xf7),
        "Han" | "Ideographic" | "CJKUnifiedIdeographs" | "CJK_Unified_Ideographs" => a(|c| matches!(c, 0x2e80..=0x2fdf | 0x3005 | 0x3007 | 0x3400..=0x4dbf | 0x4e00..=0x9fff | 0xf900..=0xfaff | 0x20000..=0x3ffff)),
        "Hiragana" => Some(Cs::Range(0x3041, 0x309f)), "Katakana" => Some(Cs::Range(0x30a0, 0x30ff)), "Hangul" => a(|c| matches!(c, 0x1100..=0x11ff | 0x3130..=0x318f | 0xac00..=0xd7af)),
        "Arabic" => a(|c| matches!(c, 0x600..=0x6ff | 0x750..=0x77f | 0x8a0..=0x8ff | 0xfb50..=0xfdff | 0xfe70..=0xfeff)), "Hebrew" => Some(Cs::Range(0x591, 0x5f4)),
        "Cyrillic" => Some(Cs::Range(0x400, 0x52f)), "Greek" => Some(Cs::Range(0x370, 0x3ff)), "Thai" => Some(Cs::Range(0xe01, 0xe5b)), "Devanagari" => Some(Cs::Range(0x900, 0x97f)),
        "Emoji" | "Extended_Pictographic" | "Emoji_Presentation" => a(|c| matches!(c, 0x1f000..=0x1faff | 0x2600..=0x27bf | 0x2300..=0x23ff)),
        "CombiningDiacriticalMarks" | "COMBINING_DIACRITICAL_MARKS" => Some(Cs::Range(0x300, 0x36f)),
        _ => None,
    }
}

struct C { p: Vec<I>, reps: usize }
impl C {
    fn emit(&mut self, i: I) -> usize { self.p.push(i); self.p.len() - 1 }
    fn go(&mut self, n: &N) {
        match n {
            N::Empty => {}
            N::One(o) => { self.emit(I::One(o.clone())); }
            N::Ins(i) => { self.emit(i.clone()); }
            N::Cat(v) => for x in v { self.go(x) },
            N::Alt(v) => {
                let mut ends = Vec::new();
                for (k, x) in v.iter().enumerate() {
                    if k + 1 < v.len() {
                        let s = self.emit(I::Split(0, 0));
                        self.go(x);
                        ends.push(self.emit(I::Jmp(0)));
                        self.p[s] = I::Split(s + 1, self.p.len());
                    } else { self.go(x) }
                }
                let e = self.p.len();
                for j in ends { self.p[j] = I::Jmp(e); }
            }
            N::Group(g, x) => { self.emit(I::Save(g * 2)); self.go(x); self.emit(I::Save(g * 2 + 1)); }
            N::Back(g, i) => { self.emit(I::Back(*g, *i)); }
            N::Look(b, neg, x) => { let l = self.emit(I::Match); self.go(x); self.emit(I::LookEnd); let (lo, hi) = width(x); self.p[l] = I::Look(*b, *neg, self.p.len(), lo, hi); }
            N::Atom(x) => { let l = self.emit(I::Match); self.go(x); self.emit(I::AtomEnd); self.p[l] = I::Atom(self.p.len()); }
            N::Rep(x, lo, hi, k) => {
                if let N::One(o) = &**x { self.emit(I::Run(o.clone(), *lo, *hi, *k)); return; }
                if *k == 2 { let y = N::Atom(Box::new(N::Rep(x.clone(), *lo, *hi, 0))); return self.go(&y); }
                if *lo == 0 && *hi == 1 {
                    let s = self.emit(I::Split(0, 0));
                    self.go(x);
                    let e = self.p.len();
                    self.p[s] = if *k == 1 { I::Split(e, s + 1) } else { I::Split(s + 1, e) };
                    return;
                }
                let slot = self.reps;
                self.reps += 1;
                self.emit(I::RepInit(slot));
                let r = self.emit(I::Match);
                self.go(x);
                self.emit(I::Jmp(r));
                self.p[r] = I::Rep(slot, *lo, *hi, r + 1, self.p.len(), *k);
            }
        }
    }
}
/// Set of characters a match can start with, for a quick scan.
fn first(n: &N, out: &mut Vec<One>) -> bool {
    match n {
        N::One(o) => { out.push(o.clone()); true }
        N::Cat(v) => v.iter().any(|x| first(x, out)),
        N::Alt(v) => v.iter().all(|x| first(x, out)),
        N::Group(_, x) | N::Atom(x) => first(x, out),
        N::Rep(x, lo, _, _) => first(x, out) && *lo > 0,
        N::Look(..) | N::Ins(_) | N::Empty => false,
        N::Back(..) => { out.push(One::AnyNl); true }
    }
}

enum Bt { Go(usize, usize), Save(usize, i32), Run(usize, usize, usize), Lazy(usize, usize, usize, u32), Rep(usize, u32, i32), Mark }

/// A pattern that was checked but not compiled yet. Programs are many times
/// bigger than their source, and most patterns of an app never see any text.
pub struct Pattern { pat: Box<[u16]>, flags: u32, re: std::cell::RefCell<Option<Rc<Regex>>> }
impl Pattern {
    pub fn new(pat: &[u16], flags: u32) -> R<Pattern> {
        let s: Vec<u32> = char::decode_utf16(pat.iter().copied()).map(|r| match r { Ok(c) => c as u32, Err(e) => e.unpaired_surrogate() as u32 }).collect();
        let mut p = P { s: &s, i: 0, fl: flags, groups: 0, names: vec![] };
        p.alt()?;
        if p.i < s.len() { return p.e(PAREN); }
        Ok(Pattern { pat: pat.into(), flags, re: Default::default() })
    }
    pub fn get(&self) -> Rc<Regex> { self.re.borrow_mut().get_or_insert_with(|| Rc::new(Regex::new(&self.pat, self.flags).unwrap_or_else(|_| unreachable!()))).clone() }
}
pub struct Matcher { pub re: Rc<Regex>, pub text: Vec<u16>, pub start: usize, pub end: usize, pub caps: Vec<i32>, pub hit_end: bool, pub matched: bool, last_end: usize, /* what may still be tried for this answer: nothing else runs meanwhile */ left: u64 }

impl Regex {
    pub fn new(pat: &[u16], flags: u32) -> R<Regex> {
        let s: Vec<u32> = char::decode_utf16(pat.iter().copied()).map(|r| match r { Ok(c) => c as u32, Err(e) => e.unpaired_surrogate() as u32 }).collect();
        let mut p = P { s: &s, i: 0, fl: flags, groups: 0, names: vec![] };
        let n = p.alt()?;
        if p.i < s.len() { return p.e(PAREN); }
        let mut c = C { p: vec![], reps: 0 };
        c.go(&n);
        c.emit(I::Match);
        let mut f = Vec::new();
        let first = if first(&n, &mut f) && !f.iter().any(|o| matches!(o, One::AnyNl | One::Any)) {
            let mut v = Vec::new();
            for o in f { v.push(match o { One::Ch(c) => Cs::Range(c, c), One::ChI(c) => Cs::Any(vec![Cs::Range(c, c), Cs::Range(upper(c), upper(c))]), One::Set(s) => { let i = s.icase; let c = s.cs.clone(); if i { return Ok(Regex { prog: c_done(&n), groups: p.groups, names: p.names, reps: c_reps(&n), first: None }); } c } _ => unreachable!() }); }
            Some(Rc::new(Set::new(Cs::Any(v), false)))
        } else { None };
        Ok(Regex { prog: c.p, groups: p.groups, names: p.names, reps: c.reps, first })
    }
}
/// How long what matches can be at least and at most, in units of UTF-16
fn width(n: &N) -> (usize, usize) {
    match n {
        N::Empty | N::Look(..) | N::Ins(_) => (0, 0),
        N::One(One::Ch(c)) => { let k = if *c > 0xffff { 2 } else { 1 }; (k, k) }
        N::One(_) => (1, 2),
        N::Cat(v) => v.iter().map(width).fold((0, 0), |a, b| (a.0 + b.0, a.1.saturating_add(b.1))),
        N::Alt(v) => v.iter().map(width).reduce(|a, b| (a.0.min(b.0), a.1.max(b.1))).unwrap_or((0, 0)),
        N::Group(_, x) | N::Atom(x) => width(x),
        N::Rep(x, lo, hi, _) => { let (a, b) = width(x); (a.saturating_mul(*lo as usize), if *hi == u32::MAX && b > 0 { usize::MAX } else { b.saturating_mul(*hi as usize) }) }
        N::Back(..) => (0, usize::MAX),
    }
}
fn c_done(n: &N) -> Vec<I> { let mut c = C { p: vec![], reps: 0 }; c.go(n); c.emit(I::Match); c.p }
fn c_reps(n: &N) -> usize { let mut c = C { p: vec![], reps: 0 }; c.go(n); c.reps }

impl Matcher {
    pub fn new(re: Rc<Regex>) -> Matcher { let n = re.groups; Matcher { re, text: vec![], start: 0, end: 0, caps: vec![-1; (n + 1) * 2], hit_end: false, matched: false, last_end: 0, left: 0 } }
    pub fn set_input(&mut self, t: Vec<u16>, s: usize, e: usize) { self.text = t; self.start = s; self.end = e; self.matched = false; self.last_end = s; self.hit_end = false; }
    #[inline]
    fn cp(&self, i: usize) -> (u32, usize) {
        let c = self.text[i] as u32;
        if c & 0xfc00 == 0xd800 && i + 1 < self.end { let l = self.text[i + 1] as u32; if l & 0xfc00 == 0xdc00 { return (0x10000 + ((c - 0xd800) << 10) + (l - 0xdc00), 2); } }
        (c, 1)
    }
    fn is_word(&self, i: usize) -> bool { let c = self.text[i] as u32; c == 95 || matches!(ctype(c), 1..=6 | 8..=10) }
    /// mode 0: anywhere it ends, 1: must end at `self.end`
    pub fn run_at(&mut self, at: usize, full: bool) -> bool { self.fresh(); self.try_at(at, full) }
    fn fresh(&mut self) { self.left = 40_000_000 + self.text.len() as u64 * 32; }
    fn try_at(&mut self, at: usize, full: bool) -> bool {
        self.caps.iter_mut().for_each(|c| *c = -1);
        let re = self.re.clone();
        let mut reps = vec![(0u32, -1i32); re.reps];
        match self.exec(&re, 0, at, full, None, &mut reps) { Some(e) => { self.caps[0] = at as i32; self.caps[1] = e as i32; self.matched = true; self.last_end = e; true } None => { self.matched = false; false } }
    }
    pub fn find_from(&mut self, from: usize) -> bool {
        let re = self.re.clone();
        let mut i = from;
        self.fresh();
        while i <= self.end && self.left > 0 {
            if let Some(f) = &re.first {
                while i < self.end { let (c, n) = self.cp(i); if f.has(c) { break; } i += n; }
                if i >= self.end { self.hit_end = true; break; }
            }
            if self.try_at(i, false) { return true; }
            if i >= self.end { break; }
            i += self.cp(i).1;
        }
        self.matched = false;
        false
    }
    pub fn find_next(&mut self) -> bool {
        let mut f = self.last_end;
        if self.matched && self.caps[0] == self.caps[1] { if f >= self.end { self.matched = false; return false; } f += self.cp(f).1; }
        self.find_from(f)
    }
    fn exec(&mut self, re: &Regex, pc0: usize, at: usize, full: bool, must: Option<usize>, reps: &mut Vec<(u32, i32)>) -> Option<usize> {
        let mut st: Vec<Bt> = Vec::new();
        let (mut pc, mut i) = (pc0, at);
        macro_rules! fail { () => {{
            loop {
                match st.pop() {
                    None => return None,
                    Some(Bt::Go(p, x)) => { pc = p; i = x; break; }
                    Some(Bt::Save(k, v)) => self.caps[k] = v,
                    Some(Bt::Rep(k, c, l)) => reps[k] = (c, l),
                    Some(Bt::Mark) => {}
                    Some(Bt::Run(p, lo, cur)) => {
                        // give one character back
                        let mut c = cur - 1;
                        if c > lo && self.text[c] & 0xfc00 == 0xdc00 && self.text[c - 1] & 0xfc00 == 0xd800 { c -= 1; }
                        if c > lo { st.push(Bt::Run(p, lo, c)); }
                        pc = p; i = c;
                        break;
                    }
                    Some(Bt::Lazy(q, p, cur, left)) => {
                        // take one more character
                        if cur < self.end { if let I::Run(o, ..) = &re.prog[q] { let (c, n) = self.cp(cur); if o.ok(c) { if left > 1 { st.push(Bt::Lazy(q, p, cur + n, left.saturating_sub(1))); } pc = p; i = cur + n; break; } } } else { self.hit_end = true; }
                    }
                }
            }
            continue;
        }} }
        loop {
            if self.left == 0 { return None; }
            self.left -= 1;
            match &re.prog[pc] {
                I::One(o) => {
                    if i >= self.end { self.hit_end = true; fail!() }
                    let (c, n) = self.cp(i);
                    if o.ok(c) { i += n; pc += 1; } else { fail!() }
                }
                I::Run(o, lo, hi, k) => {
                    let mut n = 0;
                    while n < *lo {
                        if i >= self.end { self.hit_end = true; break; }
                        let (c, w) = self.cp(i);
                        if !o.ok(c) { break; }
                        i += w; n += 1;
                    }
                    if n < *lo { fail!() }
                    if *k == 1 { if *hi > *lo { st.push(Bt::Lazy(pc, pc + 1, i, (*hi).saturating_sub(*lo))); } pc += 1; continue; }
                    let base = i;
                    while n < *hi {
                        if i >= self.end { self.hit_end = true; break; }
                        let (c, w) = self.cp(i);
                        if !o.ok(c) { break; }
                        i += w; n += 1;
                    }
                    self.left = self.left.saturating_sub(n as u64 / 8);
                    if *k == 0 && i > base { st.push(Bt::Run(pc + 1, base, i)); }
                    pc += 1;
                }
                I::Split(a, b) => { st.push(Bt::Go(*b, i)); pc = *a; }
                I::Jmp(a) => pc = *a,
                I::Save(k) => { st.push(Bt::Save(*k, self.caps[*k])); self.caps[*k] = i as i32; pc += 1; }
                I::Bol(m) => { if i == self.start || (*m && i < self.end && matches!(self.text[i - 1], 10 | 13 | 0x85 | 0x2028 | 0x2029) && !(self.text[i - 1] == 13 && self.text[i] == 10)) { pc += 1 } else { fail!() } }
                I::Eol(m) => {
                    if i >= self.end { self.hit_end = true; pc += 1; continue; }
                    let c = self.text[i];
                    let nl = matches!(c, 10 | 13 | 0x85 | 0x2028 | 0x2029) && !(c == 10 && i > self.start && self.text[i - 1] == 13);
                    if nl && (*m || i + 1 == self.end || (c == 13 && i + 2 == self.end && self.text[i + 1] == 10)) { pc += 1 } else { fail!() }
                }
                I::WordB(want) => {
                    let a = i > self.start && self.is_word(i - 1);
                    let b = if i < self.end { self.is_word(i) } else { self.hit_end = true; false };
                    if (a != b) == *want { pc += 1 } else { fail!() }
                }
                I::Start => if i == self.start { pc += 1 } else { fail!() },
                I::End => if i >= self.end { self.hit_end = true; pc += 1 } else { fail!() },
                I::EndZ => { let r = self.end - i; if r == 0 || (r == 1 && matches!(self.text[i], 10 | 13 | 0x85 | 0x2028 | 0x2029)) || (r == 2 && self.text[i] == 13 && self.text[i + 1] == 10) { pc += 1 } else { fail!() } }
                I::Last => if i == self.last_end { pc += 1 } else { fail!() },
                I::Back(g, ic) => {
                    if g * 2 + 1 >= self.caps.len() { fail!() }
                    let (s, e) = (self.caps[g * 2], self.caps[g * 2 + 1]);
                    if s < 0 || e < 0 { fail!() }
                    let n = (e - s) as usize;
                    if i + n > self.end { self.hit_end = true; fail!() }
                    let ok = (0..n).all(|k| { let (a, b) = (self.text[s as usize + k] as u32, self.text[i + k] as u32); a == b || (*ic && fold(a) == fold(b)) });
                    if ok { i += n; pc += 1 } else { fail!() }
                }
                I::Look(behind, neg, next, lo, hi) => {
                    let saved = self.caps.clone();
                    let mut ok = false;
                    if *behind { if i - self.start >= *lo { for s in (self.start.max(i.saturating_sub(*hi))..=i - lo).rev() { if self.exec(re, pc + 1, s, false, Some(i), reps).is_some() { ok = true; break; } self.caps = saved.clone(); } } }
                    else { ok = self.exec(re, pc + 1, i, false, None, reps).is_some(); }
                    if ok != *neg {
                        if ok { for (k, v) in saved.iter().enumerate() { if self.caps[k] != *v { st.push(Bt::Save(k, *v)); } } } else { self.caps = saved; }
                        pc = *next;
                    } else { self.caps = saved; fail!() }
                }
                I::LookEnd => { if must.map_or(true, |m| m == i) { return Some(i); } fail!() }
                I::Atom(next) => {
                    let saved = self.caps.clone();
                    match self.exec(re, pc + 1, i, false, None, reps) {
                        Some(e) => { for (k, v) in saved.iter().enumerate() { if self.caps[k] != *v { st.push(Bt::Save(k, *v)); } } i = e; pc = *next; }
                        None => { self.caps = saved; fail!() }
                    }
                }
                I::AtomEnd => return Some(i),
                I::RepInit(k) => { st.push(Bt::Rep(*k, reps[*k].0, reps[*k].1)); reps[*k] = (0, -1); pc += 1; }
                I::Rep(k, lo, hi, body, exit, kind) => {
                    let (n, last) = reps[*k];
                    if n < *lo { st.push(Bt::Rep(*k, n, last)); reps[*k] = (n + 1, i as i32); pc = *body; }
                    else if n >= *hi || last == i as i32 { pc = *exit; }
                    else if *kind == 1 {
                        // lazy: try leaving first
                        st.push(Bt::Rep(*k, n, last));
                        st.push(Bt::Go(*body, i));
                        reps[*k] = (n + 1, i as i32);
                        pc = *exit;
                    } else {
                        st.push(Bt::Go(*exit, i));
                        st.push(Bt::Rep(*k, n, last));
                        reps[*k] = (n + 1, i as i32);
                        pc = *body;
                    }
                }
                I::Match => { if full && i != self.end { fail!() } return Some(i); }
            }
        }
    }
}
#[cfg(test)]
mod t {
    use super::*;
    fn m(p: &str, t: &str) -> Option<Vec<i32>> { let r = Regex::new(&p.encode_utf16().collect::<Vec<_>>(), 0).unwrap_or_else(|e| panic!("{p}: {e:?}")); let mut x = Matcher::new(Rc::new(r)); let u: Vec<u16> = t.encode_utf16().collect(); let n = u.len(); x.set_input(u, 0, n); if x.find_from(0) { Some(x.caps.clone()) } else { None } }
    #[test]
    fn basics() {
        assert_eq!(m("a+b", "xaaab"), Some(vec![1, 5]));
        assert_eq!(m("(a|ab)(c|bcd)(d*)", "abcd"), Some(vec![0, 4, 0, 1, 1, 4, 4, 4]));
        assert_eq!(m("^(\\d{1,3})\\.(\\d+)$", "12.345"), Some(vec![0, 6, 0, 2, 3, 6]));
        assert_eq!(m("(?:ab){2,3}", "ababab"), Some(vec![0, 6]));
        assert_eq!(m("(?:ab){2,3}?", "ababab"), Some(vec![0, 4]));
        assert_eq!(m("a.*?c", "abcabc"), Some(vec![0, 3]));
        assert_eq!(m("(?<=\\$)\\d+", "cost $42"), Some(vec![6, 8]));
        assert_eq!(m("(?i)HeLLo", "say hello"), Some(vec![4, 9]));
        assert_eq!(m("[^,\\s]+", " ,x1 "), Some(vec![2, 4]));
        assert_eq!(m("(\\w)\\1", "hello"), Some(vec![2, 4, 2, 3]));
        assert_eq!(m("x*", "aaa"), Some(vec![0, 0]));
        assert_eq!(m("(a*)*b", "aaaaaaaaaaaaaaaaaaac"), None);
        assert_eq!(m("\\bfoo\\b", "a foo b"), Some(vec![2, 5]));
        assert_eq!(m("[a-z&&[^aeiou]]+", "aebcd"), Some(vec![2, 5]));
        assert_eq!(m("(?!foo)...", "foobar"), Some(vec![1, 4]));
        assert_eq!(m("\\p{Lu}\\p{L}*", "der Weg"), Some(vec![4, 7]));
        assert_eq!(m("(?>a+)ab", "aaab"), None);
        assert_eq!(m("(?:(a)|b)*", "ab"), Some(vec![0, 2, 0, 1]));
    }
    /// Apps and their logs know the words of Android for what a pattern has wrong
    #[test]
    fn mistakes() {
        for (p, m) in [("*a", SYNTAX), ("(?z)", SYNTAX), ("(?iz)", FLAG), ("(a", PAREN), ("(?i:a", PAREN), ("a)", PAREN), ("\\", ESCAPE), ("\\y", ESCAPE), ("[\\y]", ESCAPE), ("\\xg", ESCAPE), ("\\p{Nix}", PROPERTY),
            ("[a", BRACKET), ("[\\", BRACKET), ("[b-a]", RANGE), ("a{x}", INTERVAL), ("a{3,1}", MAX_MIN), ("\\k<n>", GROUP_NAME)] {
            assert_eq!(Pattern::new(&p.encode_utf16().collect::<Vec<_>>(), 0).err().map(|e| e.0).as_deref(), Some(m), "{p}");
        }
    }
}
