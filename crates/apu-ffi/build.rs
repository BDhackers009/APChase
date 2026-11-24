fn main() {
    uniffi::generate_scaffolding("src/apu.udl").expect("generate UniFFI scaffolding");
    println!("cargo:rerun-if-changed=src/apu.udl");
}
