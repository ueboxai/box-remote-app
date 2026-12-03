import Foundation
import UIKit
import UniformTypeIdentifiers

/// Per-file limit, same as the host
let maxUploadBytes = 50 * 1024 * 1024

/// Raw bytes per chunk. Base64 and encryption bring it to about 680 KB, which fits one relay frame (1 MB)
let uploadChunkBytes = 384 * 1024

/// Photos are scaled to this long edge before upload: the host shrinks them anyway
private let photoEdge: CGFloat = 2048

/// A file waiting above the input to be sent
struct Attachment: Identifiable, Equatable {
    let id = UUID()
    var name: String
    var mime: String
    var data: Data
    var thumbnail: UIImage?
    var progress: Double = 0
    var uploadId: String?
    var failed = false

    var isImage: Bool { mime.hasPrefix("image/") }
    var ready: Bool { uploadId != nil }

    /// A photo from the library or camera: scaled down and re-encoded as JPEG (GIFs stay as they are)
    static func photo(_ data: Data, name: String?, type: UTType?) -> Attachment? {
        let base = (name.map { ($0 as NSString).deletingPathExtension } ?? "photo-\(Int(Date().timeIntervalSince1970))")
        if type == .gif, let image = UIImage(data: data) {
            return Attachment(name: base + ".gif", mime: "image/gif", data: data, thumbnail: image.preparingThumbnail(of: thumbSize(image)))
        }
        guard let image = UIImage(data: data) else { return nil }
        let scaled = image.scaled(toLongEdge: photoEdge)
        guard let jpeg = scaled.jpegData(compressionQuality: 0.85) else { return nil }
        return Attachment(name: base + ".jpg", mime: "image/jpeg", data: jpeg, thumbnail: scaled.preparingThumbnail(of: thumbSize(scaled)))
    }

    /// A file from the Files picker. Photos picked as files are treated like photos
    static func file(_ url: URL) throws -> Attachment {
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        let size = (try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0
        if size > maxUploadBytes { throw RemoteError(status: 413, code: "tooLarge") }
        let data = try Data(contentsOf: url)
        let type = UTType(filenameExtension: url.pathExtension)
        if let type, type.conforms(to: .image), let photo = photo(data, name: url.lastPathComponent, type: type) {
            return photo
        }
        return Attachment(name: url.lastPathComponent, mime: type?.preferredMIMEType ?? "application/octet-stream", data: data)
    }

    private static func thumbSize(_ image: UIImage) -> CGSize {
        let edge: CGFloat = 200
        let scale = min(1, edge / max(image.size.width, image.size.height))
        return CGSize(width: image.size.width * scale, height: image.size.height * scale)
    }
}

extension UIImage {
    /// Scaled so the long edge is at most [edge], with orientation baked in
    func scaled(toLongEdge edge: CGFloat) -> UIImage {
        let scale = min(1, edge / max(size.width, size.height))
        let target = CGSize(width: (size.width * scale).rounded(), height: (size.height * scale).rounded())
        let format = UIGraphicsImageRendererFormat.default()
        format.scale = 1
        return UIGraphicsImageRenderer(size: target, format: format).image { _ in draw(in: CGRect(origin: .zero, size: target)) }
    }
}

private let videoExtensions: Set<String> = ["mp4", "mov", "webm", "mkv", "avi", "m4v"]
private let audioExtensions: Set<String> = ["mp3", "wav", "flac", "ogg", "m4a", "aac", "opus", "aiff"]

/// Same kinds as the attachment chips on the desktop
func fileKind(_ name: String) -> String {
    let ext = (name as NSString).pathExtension.lowercased()
    if videoExtensions.contains(ext) { return "video" }
    if audioExtensions.contains(ext) { return "audio" }
    if ext == "xlsx" || ext == "xls" { return "excel" }
    return "document"
}

func safeFileName(_ name: String) -> String {
    let bad = CharacterSet(charactersIn: "\\/:*?\"<>|")
    let cleaned = name.unicodeScalars.map { bad.contains($0) ? "_" : String($0) }.joined()
    return cleaned.isEmpty ? "file" : cleaned
}

/// File extension from an image's first bytes
func imageExtension(_ data: Data) -> String {
    let head = [UInt8](data.prefix(12))
    if head.starts(with: [0x89, 0x50, 0x4E, 0x47]) { return "png" }
    if head.starts(with: [0x47, 0x49, 0x46]) { return "gif" }
    if head.count >= 12, head[0...3] == [0x52, 0x49, 0x46, 0x46], head[8...11] == [0x57, 0x45, 0x42, 0x50] { return "webp" }
    return "jpg"
}
