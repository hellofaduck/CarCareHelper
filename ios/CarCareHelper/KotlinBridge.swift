import Foundation
import Shared

/// Data ↔ KotlinByteArray conversions for the backup zip flow (the
/// `ImportViewModel.kotlinBytes` counterpart for the bulk side; kept here so
/// backup code does not reach into the import view model). No framework
/// bridge conversion exists — `set/get(index:)` take plain Int8 values. The
/// element-wise loop is negligible for the small byte arrays Swift actually
/// converts (CSV tables, test fixtures); the big payloads (database file,
/// picked archive) never cross the bridge — Kotlin reads/writes them
/// directly through `IosZipFiles`/`IosZipSink.writeTo`.
enum KotlinBridge {
    /// Data → KotlinByteArray element-wise.
    static func bytes(from data: Data) -> KotlinByteArray {
        let bytes = KotlinByteArray(size: Int32(data.count))
        for (index, byte) in data.enumerated() {
            bytes.set(index: Int32(index), value: Int8(bitPattern: byte))
        }
        return bytes
    }

    /// KotlinByteArray → Data element-wise.
    static func data(from bytes: KotlinByteArray) -> Data {
        var data = Data(capacity: Int(bytes.size))
        for index in 0..<Int(bytes.size) {
            data.append(UInt8(bitPattern: bytes.get(index: Int32(index))))
        }
        return data
    }
}
