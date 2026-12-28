//! Where the window was: kept between starts, and given up when that screen is gone.
use serde::{Deserialize, Serialize};

pub const FIRST: (f64, f64) = (1280.0, 820.0);
pub const LEAST: (f64, f64) = (420.0, 560.0);

/// In points, so the window keeps its size on a screen with other pixels.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
pub struct Place { pub x: f64, pub y: f64, pub width: f64, pub height: f64, #[serde(default)] pub full: bool }
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Screen { pub x: f64, pub y: f64, pub width: f64, pub height: f64 }

/// The kept place if a good part of it can still be seen and its top can be reached, else `None`: the middle of the screen.
pub fn fits(kept: Option<Place>, screens: &[Screen]) -> Option<Place> {
    let place = kept.filter(|p| [p.x, p.y, p.width, p.height].iter().all(|n| n.is_finite()) && p.width >= LEAST.0 && p.height >= LEAST.1)?;
    let good = screens.iter().any(|s| {
        let wide = (place.x + place.width).min(s.x + s.width) - place.x.max(s.x);
        let high = (place.y + place.height).min(s.y + s.height) - place.y.max(s.y);
        wide >= place.width * 0.5 && high >= place.height * 0.4 && place.y >= s.y - 1.0 && place.y <= s.y + s.height - 60.0
    });
    good.then_some(place)
}
/// The first window: the usual size, or what a small screen has room for.
pub fn first(screen: Option<Screen>) -> (f64, f64) {
    screen.map_or(FIRST, |s| (FIRST.0.min(s.width * 0.94).max(LEAST.0), FIRST.1.min(s.height * 0.9).max(LEAST.1)))
}

/// The panel under the menu bar icon (Mac) or above the task bar (Windows), always whole on the screen.
pub fn panel(icon: Screen, size: (f64, f64), screen: Screen, below: bool) -> (f64, f64) {
    let gap = 8.0;
    let x = (icon.x + icon.width / 2.0 - size.0 / 2.0).clamp(screen.x + gap, (screen.x + screen.width - size.0 - gap).max(screen.x + gap));
    let y = if below { icon.y + icon.height + 4.0 } else { icon.y - size.1 - gap };
    (x, y.clamp(screen.y + gap, (screen.y + screen.height - size.1 - gap).max(screen.y + gap)))
}

#[cfg(test)]
mod tests {
    use super::*;
    const ONE: Screen = Screen { x: 0.0, y: 0.0, width: 1440.0, height: 900.0 };
    const LEFT: Screen = Screen { x: -1920.0, y: 0.0, width: 1920.0, height: 1080.0 };
    fn at(x: f64, y: f64) -> Place { Place { x, y, width: 1200.0, height: 800.0, full: false } }
    #[test]
    fn a_window_on_a_screen_that_is_still_there_comes_back() {
        assert_eq!(fits(Some(at(100.0, 40.0)), &[ONE]), Some(at(100.0, 40.0)));
        assert_eq!(fits(Some(at(-1800.0, 40.0)), &[ONE, LEFT]), Some(at(-1800.0, 40.0)));
    }
    #[test]
    fn a_screen_that_is_gone_or_a_top_out_of_reach_starts_in_the_middle() {
        assert_eq!(fits(Some(at(-1800.0, 40.0)), &[ONE]), None);
        assert_eq!(fits(Some(at(100.0, -300.0)), &[ONE]), None);
        assert_eq!(fits(Some(at(100.0, 870.0)), &[ONE]), None);
        assert_eq!(fits(Some(Place { width: 10.0, ..at(0.0, 0.0) }), &[ONE]), None);
        assert_eq!(fits(Some(Place { x: f64::NAN, ..at(0.0, 0.0) }), &[ONE]), None);
        assert_eq!(fits(None, &[ONE]), None);
    }
    #[test]
    fn a_small_screen_gets_a_smaller_window() {
        assert_eq!(first(Some(ONE)), (1280.0, 810.0));
        assert_eq!(first(Some(Screen { width: 1024.0, height: 700.0, ..ONE })), (962.56, 630.0));
        assert_eq!(first(None), FIRST);
    }
    #[test]
    fn the_panel_never_leaves_the_screen() {
        let icon = |x: f64, y: f64| Screen { x, y, width: 30.0, height: 24.0 };
        assert_eq!(panel(icon(1400.0, 0.0), (340.0, 420.0), ONE, true), (1092.0, 28.0));
        assert_eq!(panel(icon(700.0, 0.0), (340.0, 420.0), ONE, true), (545.0, 28.0));
        assert_eq!(panel(icon(1300.0, 870.0), (340.0, 420.0), ONE, false), (1092.0, 442.0));
    }
}
