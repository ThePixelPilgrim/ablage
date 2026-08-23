#![forbid(unsafe_code)]

use clap::Parser;

#[derive(Parser)]
#[command(name = "ablage", version, about = "Drain items shared from a phone into a git repository")]
struct Cli {}

fn main() {
    let _cli = Cli::parse();
}
