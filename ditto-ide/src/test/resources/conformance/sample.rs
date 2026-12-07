//! A crate's own doc.
use std::collections::HashMap;

/// A point with a name.
#[derive(Debug, Clone)]
pub struct Point<'a> { pub x: f32, pub y: f32, name: &'a str }

impl<'a> Point<'a> {
    pub fn new(x: f32, y: f32, name: &'a str) -> Self { Self { x, y, name } }
    fn length(&self) -> f32 { (self.x * self.x + self.y * self.y).sqrt() }
}

fn main() {
    let mut seen: HashMap<String, i32> = HashMap::new();
    let raw = r#"a "raw" string"#;
    for i in 0..10u8 { seen.insert(format!("{i}"), i as i32 * 2); }
    println!("{:?} {}", Point::new(1.0, 2.5e3, "p"), raw);
    match seen.get("3") { Some(v) if *v > 2 => println!("{v}"), _ => {} }
}
