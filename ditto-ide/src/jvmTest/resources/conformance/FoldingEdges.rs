// region Imports
use std::collections::HashMap;
use std::fmt;
// endregion

// region: rust-analyzer's own region
use std::io::{
    self,
    Read,
};
pub use std::sync::Arc;
pub use std::sync::Mutex;
// endregion

extern crate alloc;
extern crate core;

mod first;
mod second;
pub mod third;

const A: u32 = 1;
const B: u32 = 2;

static S: u32 = 3;
static T: u32 = 4;

type Map = HashMap<String, u32>;
type Set = std::collections::HashSet<String>;

/// A shape,
/// with sides.
pub struct Shapes {
    sides: u32,

    names: Vec<String>,
}

pub enum Kind {
    Round,
    Square { side: u32 },
}

impl Shapes {
	pub fn area(&self) -> u32 {
		let a = self.sides * 2;
		a
	}

    pub fn describe(&self) -> String {
        match self.sides {
            0 => "none".into(),
            1 => {
                "one".into()
            }
            n => format!(
                "{}",
                n
            ),
        }
    }

    fn many(
        first: u32,
        second: u32,
    ) -> u32 {
        first + second
    }

    fn bounded<T>(value: T) -> T
    where
        T: Clone,
        T: fmt::Debug,
    {
        value
    }

    fn long_return() -> Result<
        u32,
        String,
    > {
        Ok(1)
    }
}

trait Draw {
    fn draw(&self);
    fn size(&self) -> u32 {
        0
    }
}

    // #region indented marker
fn helper() {}
    // #endregion

// endregion without a start

// A comment
// run, three
// lines long.

/* A block
   comment. */

fn last() {
    let x = 1;
    let numbers = [
        1,
        2,
    ];
    let total = numbers
        .iter()
        .sum::<u32>();
    println!(
        "{} {}",
        x, total
    );
    let point = Point {
        x: 1,
        y: 2,
    };
    let Point {
        x,
        y,
    } = point;
    call(|a| {
        a + 1
    });
    if x > 0 {
        helper();
    } else {
        helper();
    }
    total
        + x
}

struct Point { x: u32, y: u32 }

macro_rules! twice {
    ($e:expr) => {
        $e;
        $e
    };
}

extern "C" {
    fn abs(input: i32) -> i32;
    fn labs(input: i64) -> i64;
}

fn call(f: impl Fn(u32) -> u32) -> u32 { f(1) }
