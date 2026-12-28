//! Every decision of the computer app, without a window or a system call, so each one has a test.
pub mod links;
pub mod mark;
pub mod page;
pub mod place;
pub mod sign_in;
pub mod toast;

#[cfg(test)]
fn site() -> url::Url {
    url::Url::parse("https://app.salesxray.in/").expect("fixed")
}
