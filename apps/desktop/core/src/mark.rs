//! The number on the Windows icons: a red disc with "1" to "9" or "9+". A Mac draws its own.

const DIGITS: [u16; 11] = [0b111_101_101_101_111, 0b010_110_010_010_111, 0b111_001_111_100_111, 0b111_001_111_001_111, 0b101_101_111_001_001, 0b111_100_111_001_111, 0b111_100_111_101_111, 0b111_001_010_010_010, 0b111_101_111_101_111, 0b111_101_111_001_111, 0b000_010_111_010_000];
const RED: [u8; 3] = [211, 48, 64];

/// Draws the disc into an RGBA picture: `size` wide, its middle at `at`.
pub fn draw(rgba: &mut [u8], width: u32, height: u32, at: (f32, f32), size: f32, text: &str) {
    let radius = size / 2.0;
    let mut put = |x: i64, y: i64, colour: [u8; 3], strength: f32| {
        if x < 0 || y < 0 || x >= i64::from(width) || y >= i64::from(height) || strength <= 0.0 { return; }
        let i = ((y * i64::from(width) + x) * 4) as usize;
        let Some(pixel) = rgba.get_mut(i..i + 4) else { return };
        let strength = strength.min(1.0);
        let under = f32::from(pixel[3]) / 255.0 * (1.0 - strength);
        let whole = strength + under;
        for c in 0..3 { pixel[c] = ((f32::from(colour[c]) * strength + f32::from(pixel[c]) * under) / whole).round() as u8; }
        pixel[3] = (whole * 255.0).round() as u8;
    };
    for y in 0..i64::from(height) { for x in 0..i64::from(width) {
        let (dx, dy) = (x as f32 + 0.5 - at.0, y as f32 + 0.5 - at.1);
        put(x, y, RED, radius - (dx * dx + dy * dy).sqrt() + 0.5);
    } }
    let letters: Vec<usize> = text.chars().filter_map(|c| if c == '+' { Some(10) } else { c.to_digit(10).map(|d| d as usize) }).collect();
    if letters.is_empty() { return; }
    let wide = letters.len() as f32 * 4.0 - 1.0;
    // One digit is four pixels a dot in 32, so it stays sharp when Windows shows it in 16.
    let scale = (size * 0.64 / 5.0).min(size * 0.74 / wide).floor().max(1.0);
    let (left, top) = ((at.0 - wide * scale / 2.0).round() as i64, (at.1 - 5.0 * scale / 2.0).round() as i64);
    let scale = scale as i64;
    for (n, letter) in letters.iter().enumerate() { for row in 0..5_i64 { for column in 0..3_i64 {
        if DIGITS[*letter] & (1 << (14 - row * 3 - column)) == 0 { continue; }
        for y in 0..scale { for x in 0..scale { put(left + (n as i64 * 4 + column) * scale + x, top + row * scale + y, [255; 3], 1.0); } }
    } } }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn at(rgba: &[u8], x: usize, y: usize) -> [u8; 4] { rgba[(y * 32 + x) * 4..][..4].try_into().unwrap() }
    #[test]
    fn a_red_disc_with_white_in_it_and_clear_corners() {
        let mut rgba = vec![0; 32 * 32 * 4];
        draw(&mut rgba, 32, 32, (16.0, 16.0), 32.0, "3");
        assert_eq!(at(&rgba, 0, 0)[3], 0);
        assert_eq!(at(&rgba, 16, 2), [211, 48, 64, 255]);
        assert!(rgba.chunks(4).any(|p| p == [255, 255, 255, 255]));
    }
    #[test]
    fn it_stays_inside_the_picture() {
        let mut rgba = vec![9; 32 * 32 * 4];
        draw(&mut rgba, 32, 32, (30.0, 2.0), 20.0, "9+");
        assert_eq!(at(&rgba, 2, 30), [9, 9, 9, 9]);
        draw(&mut [], 32, 32, (16.0, 16.0), 32.0, "9+");
    }
}
