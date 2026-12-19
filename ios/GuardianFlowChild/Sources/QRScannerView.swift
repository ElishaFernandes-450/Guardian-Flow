import SwiftUI
import UIKit
import AVFoundation

/// Scans a QR code with the camera and reports the first one it finds. Mirrors Android's
/// ML Kit-based scanner in spirit - this wraps `AVFoundation`'s own QR detection, so there is no
/// extra library to depend on. If the device has no camera (the Simulator, for example) or the
/// person declines the camera permission, `onUnavailable` fires once and the caller should fall
/// back to typing the code - the same fallback Android uses on a tablet with no camera.
struct QRScannerView: UIViewControllerRepresentable {
    let onScanned: (String) -> Void
    let onUnavailable: () -> Void

    func makeUIViewController(context: Context) -> ScannerViewController {
        let controller = ScannerViewController()
        controller.onScanned = onScanned
        controller.onUnavailable = onUnavailable
        return controller
    }

    func updateUIViewController(_ uiViewController: ScannerViewController, context: Context) {}
}

final class ScannerViewController: UIViewController, AVCaptureMetadataOutputObjectsDelegate {
    var onScanned: ((String) -> Void)?
    var onUnavailable: (() -> Void)?

    private let session = AVCaptureSession()
    private var didReport = false

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        start()
    }

    private func fail() {
        guard !didReport else { return }
        didReport = true
        DispatchQueue.main.async { [weak self] in self?.onUnavailable?() }
    }

    private func start() {
        switch AVCaptureDevice.authorizationStatus(for: .video) {
        case .authorized:
            startSession()
        case .notDetermined:
            AVCaptureDevice.requestAccess(for: .video) { [weak self] granted in
                DispatchQueue.main.async {
                    if granted { self?.startSession() } else { self?.fail() }
                }
            }
        case .denied, .restricted:
            fail()
        @unknown default:
            fail()
        }
    }

    private func startSession() {
        guard let device = AVCaptureDevice.default(for: .video),
              let input = try? AVCaptureDeviceInput(device: device) else {
            fail()
            return
        }
        guard session.canAddInput(input) else { fail(); return }
        session.addInput(input)

        let output = AVCaptureMetadataOutput()
        guard session.canAddOutput(output) else { fail(); return }
        session.addOutput(output)
        output.setMetadataObjectsDelegate(self, queue: .main)
        output.metadataObjectTypes = [.qr]

        let preview = AVCaptureVideoPreviewLayer(session: session)
        preview.frame = view.bounds
        preview.videoGravity = .resizeAspectFill
        view.layer.addSublayer(preview)

        DispatchQueue.global(qos: .userInitiated).async { [session] in session.startRunning() }
    }

    func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput metadataObjects: [AVMetadataObject], from connection: AVCaptureConnection) {
        guard !didReport,
              let code = metadataObjects.first as? AVMetadataMachineReadableCodeObject,
              code.type == .qr, let text = code.stringValue else { return }
        didReport = true
        session.stopRunning()
        onScanned?(text)
    }

    override func viewDidDisappear(_ animated: Bool) {
        super.viewDidDisappear(animated)
        if session.isRunning { session.stopRunning() }
    }
}
