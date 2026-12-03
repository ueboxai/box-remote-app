import SwiftUI
import UIKit

/// Attachments waiting above the input: photos as thumbnails, files as chips. Each shows upload progress;
/// a failed one can be retried.
struct AttachmentTray: View {
    let items: [Attachment]
    let onRemove: (Attachment) -> Void
    let onRetry: (Attachment) -> Void

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(items) { item in
                    if item.isImage, let thumb = item.thumbnail {
                        Image(uiImage: thumb)
                            .resizable()
                            .scaledToFill()
                            .frame(width: 60, height: 60)
                            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                            .overlay { UploadOverlay(item: item, onRetry: onRetry) }
                            .overlay(alignment: .topTrailing) { RemoveButton { onRemove(item) } }
                    } else {
                        HStack(spacing: 8) {
                            Image(systemName: fileIcon(item.name))
                                .font(.system(size: 15))
                                .foregroundStyle(Rb.textSecondary)
                            Text(item.name)
                                .font(.rbLabel)
                                .foregroundStyle(Rb.text)
                                .lineLimit(1)
                                .truncationMode(.middle)
                                .frame(maxWidth: 140, alignment: .leading)
                        }
                        .padding(.horizontal, 12)
                        .frame(height: 60)
                        .background(Rb.raised, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                        .overlay { UploadOverlay(item: item, onRetry: onRetry) }
                        .overlay(alignment: .topTrailing) { RemoveButton { onRemove(item) } }
                    }
                }
            }
            .padding(.horizontal, 12)
            .padding(.top, 12)
        }
    }
}

private struct UploadOverlay: View {
    let item: Attachment
    let onRetry: (Attachment) -> Void

    var body: some View {
        if item.failed {
            Button { onRetry(item) } label: {
                Image(systemName: "arrow.clockwise")
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(.white)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(Rb.danger.opacity(0.75), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            }
            .accessibilityLabel(Text("Upload failed"))
        } else if !item.ready {
            ZStack {
                RoundedRectangle(cornerRadius: 12, style: .continuous).fill(.black.opacity(0.35))
                ProgressView(value: max(0.02, item.progress))
                    .progressViewStyle(.circular)
                    .tint(.white)
            }
        }
    }
}

private struct RemoveButton: View {
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: "xmark")
                .font(.system(size: 9, weight: .bold))
                .foregroundStyle(Rb.onInverse)
                .frame(width: 20, height: 20)
                .background(Rb.inverse, in: Circle())
        }
        .accessibilityLabel(Text("Remove"))
        .offset(x: 6, y: -6)
    }
}

func fileIcon(_ name: String) -> String {
    switch fileKind(name) {
    case "video": "film"
    case "audio": "waveform"
    case "excel": "tablecells"
    default: "doc"
    }
}

/// Photos the user just sent, drawn from this phone until the host's copy arrives
struct LocalImages: View {
    let images: [Data]

    var body: some View {
        HStack(spacing: 8) {
            ForEach(Array(images.enumerated()), id: \.offset) { _, data in
                if let image = UIImage(data: data) {
                    Image(uiImage: image)
                        .resizable()
                        .scaledToFill()
                        .frame(width: 140, height: 140)
                        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
            }
        }
    }
}

/// The system camera; returns the photo's JPEG data
struct CameraPicker: UIViewControllerRepresentable {
    let onPhoto: (Data) -> Void
    @Environment(\.dismiss) private var dismiss

    func makeUIViewController(context: Context) -> UIImagePickerController {
        let picker = UIImagePickerController()
        picker.sourceType = .camera
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ controller: UIImagePickerController, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    final class Coordinator: NSObject, UIImagePickerControllerDelegate, UINavigationControllerDelegate {
        let parent: CameraPicker

        init(_ parent: CameraPicker) {
            self.parent = parent
        }

        func imagePickerController(_ picker: UIImagePickerController, didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]) {
            if let image = info[.originalImage] as? UIImage, let data = image.jpegData(compressionQuality: 0.95) {
                parent.onPhoto(data)
            }
            parent.dismiss()
        }

        func imagePickerControllerDidCancel(_ picker: UIImagePickerController) {
            parent.dismiss()
        }
    }
}
