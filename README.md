# DriveCore

Universal OBD2 Vehicle Telemetry and Trip Tracking.

DriveCore is an Android application focused on automatic trip logging, OBD-II telemetry, fuel tracking and per-trip cost reports.

## First test vehicle

- Jeep Compass Longitude 2.0, model year 2021.
- The app is being designed for multiple OBD-II compatible vehicles; the Compass is the first validation vehicle.

## Planned features

- Automatic trip start/end detection.
- ELM327-compatible OBD-II connection over Bluetooth Classic and BLE (depending on adapter).
- Live vehicle data when exposed by the ECU.
- GPS-assisted distance and route recording.
- Fuel usage and per-trip cost calculation, with the data source and calculation method identified.
- Manual refueling log with fuel type, price per liter, liters, total paid and odometer.
- Trip history, vehicle profiles and PDF/CSV reports.
- Android Auto integration only through supported Car App Library categories and APIs.

## Build

The GitHub Actions workflow builds a debug APK on pushes to `main`, pull requests, and manual workflow dispatch.

After a successful run, download the `DriveCore-debug` artifact from the workflow run.

## Technical baseline

- Kotlin
- Jetpack Compose
- Android SDK 36
- Minimum Android SDK 26
- Gradle 8.13
- JDK 17

## Accuracy notes

OBD-II availability varies by vehicle, ECU, protocol and adapter. Standard PIDs will be queried first; manufacturer-specific data will only be added after being verified on a vehicle. Fuel consumption and remaining range must clearly identify whether they are ECU-reported or calculated from available sensor data and user-entered refueling records.

## Development status

Initial Android project scaffold. OBD-II communication, background trip tracking, persistence and reporting are the next implementation stages.
