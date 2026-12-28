//! Who signed an APK. The certificates are read, not verified: the file was
//! chosen by the owner of the device, and checking a digest over all of it
//! would read hundreds of megabytes.
use crate::zip::Zip;
/// First `n` bytes behind a length prefix of 32 bits, and what follows.
fn part(b: &[u8]) -> Option<(&[u8], &[u8])> { let n = u32::from_le_bytes(b.get(..4)?.try_into().ok()?) as usize; Some((b.get(4..4 + n)?, &b[4 + n..])) }
fn at(d: &'static [u8], o: usize, n: usize) -> &'static [u8] { crate::mem::at(d, o, n); &d[o..o + n] }
/// One DER element: tag, content, whole element, rest.
fn der(b: &[u8]) -> Option<(u8, &[u8], &[u8], &[u8])> {
    let (t, l) = (*b.first()?, *b.get(1)? as usize);
    let (h, n) = if l < 128 { (2, l) } else { let k = l & 127; if k > 4 { return None; } (2 + k, b.get(2..2 + k)?.iter().fold(0usize, |a, x| a << 8 | *x as usize)) };
    Some((t, b.get(h..h + n)?, &b[..h + n], &b[h + n..]))
}
/// (scheme, current certificates in DER, signing-certificate history in DER)
pub fn read(z: &Zip) -> Option<(u32, Vec<Vec<u8>>, Vec<Vec<u8>>)> {
    let cd = z.cd;
    if cd > 32 {
        let foot = at(z.data, cd - 24, 24);
        if foot.ends_with(b"APK Sig Block 42") {
            let n = u64::from_le_bytes(foot[..8].try_into().unwrap()) as usize;
            if (24..=cd).contains(&n) {
                let mut b = at(z.data, cd - n, n - 24);
                let mut found: Vec<(u32, &[u8])> = vec![];
                while b.len() > 12 { let l = u64::from_le_bytes(b[..8].try_into().unwrap()) as usize; if l < 4 || l > b.len() - 8 { break; } found.push((u32::from_le_bytes(b[8..12].try_into().unwrap()), &b[12..8 + l])); b = &b[8 + l..]; }
                for (id, scheme) in [(0xf053_68c0, 3), (0x7109_871a, 2)] {
                    if let Some((v, history)) = found.iter().find(|f| f.0 == id).and_then(|f| signers(f.1, scheme)) { if !v.is_empty() { return Some((scheme, v, history)); } }
                }
            }
        }
    }
    for i in 0..z.count {
        let e = crate::zip::Entry::at(z.nth(i));
        if e.name.starts_with(b"META-INF/") && [&b".RSA"[..], b".DSA", b".EC"].iter().any(|x| e.name.ends_with(x)) { let d = z.read(std::str::from_utf8(e.name).ok()?)?; return pkcs7(&d).map(|c| (1, vec![c], vec![])); }
    }
    None
}
fn signers(v: &[u8], scheme: u32) -> Option<(Vec<Vec<u8>>, Vec<Vec<u8>>)> {
    let mut l = part(v)?.0;
    let mut o = vec![];
    let mut history = vec![];
    while !l.is_empty() {
        let (s, r) = part(l)?;
        let signed = part(s)?.0;
        let (_digests, x) = part(signed)?;
        let (certificates, x) = part(x)?;
        let own = part(certificates)?.0.to_vec(); // the first one is the signer's own
        if scheme == 3 {
            // v3 signed data: digests, certificates, min/max SDK, attributes.
            let mut attrs = part(x.get(8..)?)?.0;
            while !attrs.is_empty() {
                let (attr, rest) = part(attrs)?;
                if attr.len() >= 4 && u32::from_le_bytes(attr[..4].try_into().ok()?) == 0x3ba0_6f8c {
                    if let Some(lineage) = lineage(&attr[4..]) {
                        // Android exposes history only for one signer, oldest
                        // first and current last. A lineage ending elsewhere
                        // does not prove this signer's history.
                        if lineage.last() == Some(&own) { history = lineage; }
                    }
                }
                attrs = rest;
            }
        }
        o.push(own);
        l = r;
    }
    if o.len() != 1 { history.clear(); }
    Some((o, history))
}
/// Proof-of-rotation lineage: version 1, then length-prefixed nodes whose
/// signed data starts with a length-prefixed DER certificate.
fn lineage(v: &[u8]) -> Option<Vec<Vec<u8>>> {
    if v.len() < 4 || u32::from_le_bytes(v[..4].try_into().ok()?) != 1 { return None; }
    let mut rest = &v[4..];
    let mut certs = vec![];
    while !rest.is_empty() {
        let (node, next) = part(rest)?;
        let signed = part(node)?.0;
        let (cert, tail) = part(signed)?;
        if cert.is_empty() || tail.len() < 4 { return None; }
        certs.push(cert.to_vec());
        rest = next;
    }
    if certs.is_empty() { None } else { Some(certs) }
}
/// The first certificate of a PKCS #7 SignedData.
fn pkcs7(d: &[u8]) -> Option<Vec<u8>> {
    let c = der(d)?.1;
    let r = der(c)?.3; // behind the object identifier
    let mut s = der(der(r)?.1)?.1;
    while !s.is_empty() { let (t, v, _, n) = der(s)?; if t == 0xa0 { return der(v).map(|c| c.2.to_vec()); } s = n; }
    None
}

#[cfg(test)]
mod tests {
    use super::*;
    fn lp(b: &[u8]) -> Vec<u8> { let mut o = (b.len() as u32).to_le_bytes().to_vec(); o.extend_from_slice(b); o }
    fn seq(parts: &[Vec<u8>]) -> Vec<u8> { lp(&parts.concat()) }
    #[test]
    fn v3_lineage_is_history() {
        let old = b"old-cert".to_vec();
        let new = b"new-cert".to_vec();
        let node = |cert: &[u8]| {
            let mut signed = lp(cert);
            signed.extend_from_slice(&0u32.to_le_bytes());
            let mut node = lp(&signed);
            node.extend_from_slice(&31u32.to_le_bytes()); // flags
            node.extend_from_slice(&0u32.to_le_bytes()); // next signature algorithm
            node.extend_from_slice(&lp(&[]));
            lp(&node)
        };
        let mut lineage = 1u32.to_le_bytes().to_vec();
        lineage.extend(node(&old));
        lineage.extend(node(&new));
        let mut attr = 0x3ba0_6f8cu32.to_le_bytes().to_vec();
        attr.extend(lineage);
        let mut signed = seq(&[]);
        signed.extend(seq(&[lp(&new)]));
        signed.extend_from_slice(&28u32.to_le_bytes());
        signed.extend_from_slice(&i32::MAX.to_le_bytes());
        signed.extend(seq(&[lp(&attr)]));
        let signer = lp(&lp(&signed));
        assert_eq!(signers(&seq(&[signer]), 3), Some((vec![new.clone()], vec![old, new])));
    }
}
