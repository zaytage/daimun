import CoreLocation

/// Asks macOS where this Mac is, for the "are you travelling?" check. Asks permission the first time.
/// The answer only goes to the page, which compares it with the bundled city list; nothing is uploaded.
final class Locator: NSObject, CLLocationManagerDelegate {
    private let manager = CLLocationManager()
    private var waiting: [(CLLocation?) -> Void] = []

    override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyKilometer
    }

    func locate(_ done: @escaping (CLLocation?) -> Void) {
        waiting.append(done)
        guard waiting.count == 1 else { return } // a request is already running
        switch manager.authorizationStatus {
        case .notDetermined: manager.requestWhenInUseAuthorization()
        case .denied, .restricted: finish(nil)
        default: manager.requestLocation()
        }
    }

    private func finish(_ loc: CLLocation?) {
        let w = waiting
        waiting = []
        w.forEach { $0(loc) }
    }

    func locationManagerDidChangeAuthorization(_ m: CLLocationManager) {
        guard !waiting.isEmpty else { return }
        switch m.authorizationStatus {
        case .notDetermined: break
        case .denied, .restricted: finish(nil)
        default: m.requestLocation()
        }
    }

    func locationManager(_ m: CLLocationManager, didUpdateLocations locations: [CLLocation]) { finish(locations.last) }
    func locationManager(_ m: CLLocationManager, didFailWithError error: Error) { finish(nil) }
}
