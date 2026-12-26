//! The number on the Windows icons: a red disc with "1" to "9" or "9+". A Mac draws its own.

/// "0" to "9" and "+", six dots wide and eight high, two dots thick.
const DIGITS: [[u8; 8]; 11] = [
    [0b011110, 0b110011, 0b110011, 0b110011, 0b110011, 0b110011, 0b110011, 0b011110],
    [0b001100, 0b011100, 0b111100, 0b001100, 0b001100, 0b001100, 0b001100, 0b111111],
    [0b011110, 0b110011, 0b000011, 0b000110, 0b001100, 0b011000, 0b110000, 0b111111],
    [0b011110, 0b110011, 0b000011, 0b001110, 0b000011, 0b000011, 0b110011, 0b011110],
    [0b000110, 0b001110, 0b011110, 0b110110, 0b110110, 0b111111, 0b000110, 0b000110],
    [0b111111, 0b110000, 0b111110, 0b000011, 0b000011, 0b000011, 0b110011, 0b011110],
    [0b011110, 0b110011, 0b110000, 0b111110, 0b110011, 0b110011, 0b110011, 0b011110],
    [0b111111, 0b000011, 0b000110, 0b000110, 0b001100, 0b001100, 0b011000, 0b011000],
    [0b011110, 0b110011, 0b110011, 0b011110, 0b110011, 0b110011, 0b110011, 0b011110],
    [0b011110, 0b110011, 0b110011, 0b110011, 0b011111, 0b000011, 0b110011, 0b011110],
    [0b000000, 0b001100, 0b001100, 0b111111, 0b111111, 0b001100, 0b001100, 0b000000],
];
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
    let wide = letters.len() as f32 * 7.0 - 1.0;
    let scale = (size * 0.5 / 8.0).min(size * 0.82 / wide);
    // On even points, so a dot stays sharp when Windows shows 32 points in 16.
    let even = |start: f32| (start / 2.0).round() * 2.0;
    let (left, top) = (even(at.0 - wide * scale / 2.0), even(at.1 - 4.0 * scale));
    let white = |x: f32, y: f32| {
        let (column, row) = ((x - left) / scale, (y - top) / scale);
        if column < 0.0 || !(0.0..8.0).contains(&row) { return false; }
        let (letter, dot) = (column as usize / 7, column as usize % 7);
        dot < 6 && letters.get(letter).is_some_and(|digit| DIGITS[*digit][row as usize] & (32_u8 >> dot) != 0)
    };
    for y in 0..i64::from(height) { for x in 0..i64::from(width) {
        // Sixteen looks at each point make the edges smooth.
        let seen = (0..16_u8).filter(|n| white(x as f32 + (n % 4) as f32 / 4.0 + 0.125, y as f32 + (n / 4) as f32 / 4.0 + 0.125)).count();
        put(x, y, [255; 3], seen as f32 / 16.0);
    } }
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
