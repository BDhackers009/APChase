use apu_snapshot::{
    apu_week_monday_from_utc, decode_payload, fetch_campus_payload, parse_cli_args, parse_rows,
    run_job, Dst, JobOptions, LocalStore, S3Config, S3Store, SnapshotStore, USAGE,
};
use chrono::Utc;
use std::{env, fs, process, time::Instant};

fn main() {
    process::exit(run_main());
}

fn run_main() -> i32 {
    let started = Instant::now();
    let args: Vec<String> = env::args().skip(1).collect();

    if args.is_empty() {
        eprintln!("error: missing subcommand\n\n{USAGE}");
        return 2;
    }
    if matches!(args[0].as_str(), "--help" | "-h" | "help") {
        println!("{USAGE}");
        return 0;
    }
    if args[0] != "run" {
        eprintln!("error: expected the `run` subcommand\n\n{USAGE}");
        return 2;
    }

    let tokens = &args[1..];
    if tokens
        .iter()
        .any(|token| token == "--help" || token == "-h")
    {
        println!("{USAGE}");
        return 0;
    }

    let cli = match parse_cli_args(tokens) {
        Ok(cli) => cli,
        Err(error) => {
            eprintln!("error: {error}\n\n{USAGE}");
            return error.kind().exit_code();
        }
    };

    // S3 configuration is validated here, before any network request for the
    // campus payload, so a missing credential fails with exit 2 immediately.
    let store: Box<dyn SnapshotStore> = match &cli.dst {
        Dst::Local(path) => Box::new(LocalStore::new(path.clone())),
        Dst::S3(bucket) => {
            let config = match S3Config::from_env(Some(bucket)) {
                Ok(config) => config,
                Err(error) => {
                    eprintln!("error: {error}");
                    return error.kind().exit_code();
                }
            };
            match S3Store::new(config) {
                Ok(store) => Box::new(store),
                Err(error) => {
                    eprintln!("error: {error}");
                    return error.kind().exit_code();
                }
            }
        }
    };

    let raw = match &cli.input {
        Some(path) => match fs::read(path) {
            Ok(bytes) => bytes,
            Err(error) => {
                eprintln!("error: cannot read input file {}: {error}", path.display());
                return 1;
            }
        },
        None => match fetch_campus_payload() {
            Ok(bytes) => bytes,
            Err(error) => {
                eprintln!("error: {error}");
                return error.kind().exit_code();
            }
        },
    };

    let decoded = match decode_payload(&raw) {
        Ok(bytes) => bytes,
        Err(error) => {
            eprintln!("error: {error}");
            return error.kind().exit_code();
        }
    };
    let rows = match parse_rows(&decoded) {
        Ok(rows) => rows,
        Err(error) => {
            eprintln!("error: {error}");
            return error.kind().exit_code();
        }
    };

    let week_start = cli
        .week
        .unwrap_or_else(|| apu_week_monday_from_utc(Utc::now()));
    let options = JobOptions {
        week_start,
        dry_run: cli.dry_run,
        limit_intakes: cli.limit_intakes,
        state_path: cli.state_path.clone(),
        reconcile: cli.reconcile,
    };
    let now = || Utc::now();

    match run_job(&*store, &rows, &options, &now) {
        Ok(mut outcome) => {
            outcome.summary.wall_seconds = started.elapsed().as_secs_f64();
            println!("{}", outcome.summary);
            let exit_code = if outcome.group_errors.is_empty() {
                0
            } else {
                1
            };
            for error in &outcome.group_errors {
                eprintln!("error: {error}");
            }
            exit_code
        }
        Err(error) => {
            eprintln!("error: {error}");
            error.kind().exit_code()
        }
    }
}
