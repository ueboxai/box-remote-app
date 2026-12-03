import AVFoundation
import SwiftUI
import UIKit

struct PairView: View {
    @EnvironmentObject private var remote: Remote
    @Binding var incomingLink: String?
    var canGoBack: Bool
    var onPaired: () -> Void

    @State private var busy = false
    @State private var error: String?
    @State private var scanning = false

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Spacer()
            BrandMark(size: 56, breathe: busy)
            Text("Connect a computer")
                .font(.rbDisplay)
                .foregroundStyle(Rb.text)
                .padding(.top, 36)
            Button {
                error = nil
                scanning = true
            } label: {
                if busy {
                    ProgressView().tint(Rb.onInverse)
                } else {
                    Label("Scan QR code", systemImage: "qrcode.viewfinder")
                }
            }
            .buttonStyle(RbButtonStyle(kind: .primary))
            .frame(height: 56)
            .disabled(busy)
            .padding(.top, 40)
            Button(action: paste) {
                Label("Paste link", systemImage: "doc.on.clipboard")
            }
            .buttonStyle(RbButtonStyle(kind: .secondary))
            .disabled(busy)
            .padding(.top, 12)
            Text(error ?? " ")
                .font(.rbBodySmall)
                .foregroundStyle(Rb.danger)
                .frame(minHeight: 56, alignment: .leading)
            Spacer()
        }
        .padding(.horizontal, 28)
        .frame(maxWidth: 480)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Rb.page.ignoresSafeArea())
        .navigationBarBackButtonHidden(busy)
        .toolbar(canGoBack ? .visible : .hidden, for: .navigationBar)
        .fullScreenCover(isPresented: $scanning) {
            ScanView { text in
                scanning = false
                submit(text)
            } onClose: {
                scanning = false
            }
        }
        .task(id: incomingLink) {
            if let link = incomingLink, !link.isEmpty {
                incomingLink = nil
                submit(link)
            }
        }
    }

    private func paste() {
        let text = UIPasteboard.general.string ?? ""
        if PairingLink.find(text) == nil {
            error = String(localized: "No pairing link in the clipboard")
        } else {
            submit(text)
        }
    }

    private func submit(_ raw: String) {
        guard let link = PairingLink.find(raw) else {
            error = String(localized: "This is not a pairing link")
            return
        }
        busy = true
        error = nil
        Task {
            defer { busy = false }
            do {
                try await remote.pair(link)
                onPaired()
            } catch let failure as RemoteError {
                error = switch failure.status {
                case 429: String(localized: "Too many attempts. Try again in a minute")
                case 426: String(localized: "This computer needs a newer Rebox. Update the app first")
                default: String(localized: "Pairing code is wrong or expired. Create a new link")
                }
            } catch is KeychainError {
                self.error = String(localized: "Action failed")
            } catch {
                self.error = String(localized: "Can't reach the computer. Check that it's on the same network and remote access is on")
            }
        }
    }
}

struct ScanView: View {
    var onCode: (String) -> Void
    var onClose: () -> Void
    @State private var allowed: Bool?

    var body: some View {
        ZStack(alignment: .topLeading) {
            Color.black.ignoresSafeArea()
            if allowed == true {
                QRScanner(onCode: onCode).ignoresSafeArea()
                RoundedRectangle(cornerRadius: 28, style: .continuous)
                    .strokeBorder(.white.opacity(0.85), lineWidth: 3)
                    .frame(width: 260, height: 260)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if allowed == false {
                VStack(spacing: 20) {
                    Text("Scanning needs camera access")
                        .font(.rbBodyLarge)
                        .foregroundStyle(.white)
                    Button("Open settings") {
                        if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
                    }
                    .buttonStyle(RbButtonStyle(kind: .secondary))
                    .frame(width: 200)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
            Button(action: onClose) {
                Image(systemName: "xmark")
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(.white)
                    .frame(width: 44, height: 44)
                    .background(.white.opacity(0.15), in: Circle())
            }
            .accessibilityLabel(Text("Close"))
            .padding(16)
        }
        .task {
            guard AVCaptureDevice.default(for: .video) != nil else {
                allowed = false
                return
            }
            switch AVCaptureDevice.authorizationStatus(for: .video) {
            case .authorized: allowed = true
            case .notDetermined: allowed = await AVCaptureDevice.requestAccess(for: .video)
            default: allowed = false
            }
        }
    }
}

private struct QRScanner: UIViewControllerRepresentable {
    var onCode: (String) -> Void

    func makeUIViewController(context: Context) -> ScannerController {
        let controller = ScannerController()
        controller.onCode = onCode
        return controller
    }

    func updateUIViewController(_ controller: ScannerController, context: Context) {}
}

final class ScannerController: UIViewController, AVCaptureMetadataOutputObjectsDelegate {
    var onCode: ((String) -> Void)?
    private let session = AVCaptureSession()
    private var preview: AVCaptureVideoPreviewLayer?
    private var done = false

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        guard let device = AVCaptureDevice.default(for: .video),
              let input = try? AVCaptureDeviceInput(device: device),
              session.canAddInput(input)
        else { return }
        session.addInput(input)
        let output = AVCaptureMetadataOutput()
        guard session.canAddOutput(output) else { return }
        session.addOutput(output)
        output.setMetadataObjectsDelegate(self, queue: .main)
        output.metadataObjectTypes = [.qr]
        let layer = AVCaptureVideoPreviewLayer(session: session)
        layer.videoGravity = .resizeAspectFill
        view.layer.addSublayer(layer)
        preview = layer
        let session = session
        DispatchQueue.global(qos: .userInitiated).async { session.startRunning() }
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        preview?.frame = view.bounds
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        let session = session
        DispatchQueue.global(qos: .userInitiated).async { session.stopRunning() }
    }

    func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput objects: [AVMetadataObject], from connection: AVCaptureConnection) {
        guard !done else { return }
        for object in objects {
            guard let code = (object as? AVMetadataMachineReadableCodeObject)?.stringValue,
                  PairingLink.find(code) != nil
            else { continue }
            done = true
            UINotificationFeedbackGenerator().notificationOccurred(.success)
            onCode?(code)
            return
        }
    }
}
