//! SVG drawn by resvg: its shapes, paints, style sheets, text (in the system's fonts), markers, masks, filters and the
//! pictures it names, at the size it is shown, so its edges are sharp on any screen.

use resvg::tiny_skia::{Pixmap, Transform};
use resvg::usvg::{self, fontdb};
use std::path::Path;
use std::sync::LazyLock;

/// The most pixels across or down a drawing, and in all (64 MiB of them): an SVG may say any size.
const MOST_ACROSS: f32 = 8192.0;
const MOST_PIXELS: f32 = (16 << 20) as f32;

/// An SVG drawn: the size it says it is, in its own pixels, and its pixels, premultiplied RGBA.
pub struct Drawing {
    pub width: f32,
    pub height: f32,
    pub pixels: Pixmap,
}

impl Drawing {
    /// As ditto_ide.h gives it: `0`, the two sizes and the pixels.
    pub(crate) fn answer(&self) -> Vec<u8> {
        let mut out = Vec::with_capacity(17 + self.pixels.data().len());
        out.push(b'0');
        out.extend_from_slice(&self.width.to_le_bytes());
        out.extend_from_slice(&self.height.to_le_bytes());
        out.extend_from_slice(&self.pixels.width().to_le_bytes());
        out.extend_from_slice(&self.pixels.height().to_le_bytes());
        out.extend_from_slice(self.pixels.data());
        out
    }
}

/// The system's fonts, read once, as the first text is drawn.
static FONTS: LazyLock<usvg::FontdbResolver> = LazyLock::new(|| usvg::FontdbResolver::new(system_fonts));

fn system_fonts() -> fontdb::Database {
    let mut fonts = fontdb::Database::new();
    fonts.load_system_fonts();
    // Each generic family must name a font this system has: a text asking for no font (or one not there) is drawn in
    // the serif one, as a browser draws it, and is not drawn at all where there is none.
    let has = |fonts: &fontdb::Database, name: &str| fonts.faces().any(|face| face.families.iter().any(|(family, _)| family == name));
    let first = |fonts: &fontdb::Database, names: &[&str]| names.iter().find(|name| has(fonts, name)).map(|name| name.to_string());
    if let Some(name) = first(&fonts, &["Times New Roman", "Times", "Liberation Serif", "DejaVu Serif", "Noto Serif"]) {
        fonts.set_serif_family(name);
    }
    if let Some(name) = first(&fonts, &["Arial", "Helvetica", "Liberation Sans", "DejaVu Sans", "Noto Sans"]) {
        fonts.set_sans_serif_family(name);
    }
    if let Some(name) = first(&fonts, &["Courier New", "Courier", "Liberation Mono", "DejaVu Sans Mono", "Noto Sans Mono"]) {
        fonts.set_monospace_family(name);
    }
    fonts
}

/// [data] (SVG, or SVG compressed) drawn to fit [width] by [height] (0: as it is) and never larger than it is, [density]
/// device pixels to each of its own; the files it names are read from [directory]. Why, where it cannot be drawn.
pub fn draw(data: &[u8], directory: Option<&Path>, width: f32, height: f32, density: f32) -> Result<Drawing, String> {
    let options = usvg::Options { resources_dir: directory.map(Path::to_path_buf), ..usvg::Options::default() };
    let resolvers = usvg::Resolvers { font: &*FONTS, ..usvg::Resolvers::default() };
    let tree = usvg::Tree::from_data(data, &options, &resolvers).map_err(|why| why.to_string())?;
    let size = tree.size();
    let (own_width, own_height) = (size.width(), size.height());
    let mut scale = 1.0f32;
    if width > 0.0 {
        scale = scale.min(width / own_width);
    }
    if height > 0.0 {
        scale = scale.min(height / own_height);
    }
    scale *= if density > 0.0 { density } else { 1.0 };
    scale = scale.min(MOST_ACROSS / own_width.max(own_height)).min((MOST_PIXELS / (own_width * own_height)).sqrt());
    let across = (own_width * scale).round().max(1.0) as u32;
    let down = (own_height * scale).round().max(1.0) as u32;
    let mut pixels = Pixmap::new(across, down).ok_or("it is too large to draw")?;
    resvg::render(&tree, Transform::from_scale(across as f32 / own_width, down as f32 / own_height), &mut pixels.as_mut());
    Ok(Drawing { width: own_width, height: own_height, pixels })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn colour(drawing: &Drawing, x: u32, y: u32) -> [u8; 4] {
        let pixel = drawing.pixels.pixel(x, y).expect("a pixel");
        [pixel.red(), pixel.green(), pixel.blue(), pixel.alpha()]
    }

    const SQUARE: &str = "<svg xmlns='http://www.w3.org/2000/svg' width='100' height='50'>\
        <style>.a { fill: #ff0000 }</style><rect class='a' width='50' height='50'/></svg>";

    #[test]
    fn drawn_at_its_own_size_by_its_style_sheet() {
        let drawn = draw(SQUARE.as_bytes(), None, 600.0, 400.0, 1.0).expect("drawn");
        assert_eq!((drawn.width, drawn.height, drawn.pixels.width(), drawn.pixels.height()), (100.0, 50.0, 100, 50));
        assert_eq!(colour(&drawn, 25, 25), [255, 0, 0, 255]);
        assert_eq!(colour(&drawn, 75, 25), [0, 0, 0, 0]);
    }

    #[test]
    fn scaled_down_to_fit_and_sharp_on_a_dense_screen() {
        let small = draw(SQUARE.as_bytes(), None, 50.0, 400.0, 1.0).expect("drawn");
        assert_eq!((small.pixels.width(), small.pixels.height()), (50, 25));
        let dense = draw(SQUARE.as_bytes(), None, 600.0, 400.0, 2.0).expect("drawn");
        assert_eq!((dense.pixels.width(), dense.pixels.height()), (200, 100));
    }

    #[test]
    fn text_is_drawn_whatever_font_it_asks_for() {
        for font in ["", " font-family='sans-serif'", " font-family='No Such Font'"] {
            let svg = format!("<svg xmlns='http://www.w3.org/2000/svg' width='100' height='40'><text x='5' y='30' font-size='30'{font}>Ab</text></svg>");
            let drawn = draw(svg.as_bytes(), None, 0.0, 0.0, 1.0).expect("drawn");
            assert!(drawn.pixels.data().chunks(4).any(|pixel| pixel[3] > 0), "no text with{font}");
        }
    }

    #[test]
    fn a_huge_one_is_drawn_no_larger_than_can_be_held() {
        let huge = "<svg xmlns='http://www.w3.org/2000/svg' width='1000000' height='1000000'/>";
        let drawn = draw(huge.as_bytes(), None, 0.0, 0.0, 1.0).expect("drawn");
        assert!(drawn.pixels.width() * drawn.pixels.height() <= 16 << 20);
    }

    #[test]
    fn one_that_is_not_svg_says_why() {
        assert!(draw(b"<svg", None, 0.0, 0.0, 1.0).is_err());
    }
}
