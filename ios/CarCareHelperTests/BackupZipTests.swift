import Foundation
import Testing
@testable import CarCareHelper
import Shared

/// Shared zip fixture builders for the backup tests: zips are written through
/// the production path (`ZipBackupWriter` + `IosZipSink`), so every fixture
/// exercises the same layout the export produces.
enum ZipFixtures {
    static let manifestCreatedAt: Int64 = 1_763_000_000_000

    /// The exact manifest shape `ZipBackupWriter` emits.
    static func manifestJson(
        app: String = "CarCareHelper",
        createdAt: Int64 = manifestCreatedAt,
        files: [String] = [],
    ) -> Data {
        let names = files.map { "\"\($0)\"" }.joined(separator: ",")
        return Data(
            "{\"app\":\"\(app)\",\"schemaVersion\":1,\"createdAtEpochMillis\":\(createdAt),\"files\":[\(names)]}".utf8,
        )
    }

    /// Packs [entries] through the production writer (manifest NOT added —
    /// callers list it explicitly, no-manifest fixtures need its absence).
    static func makeZip(
        entries: [(name: String, bytes: Data)],
        createdAt: Int64 = manifestCreatedAt,
    ) -> Data {
        let sink = IosZipSink(createdAtEpochMillis: createdAt)
        let contents = entries.map { entry in
            NamedContent(name: entry.name, open: { KotlinBridge.bytes(from: entry.bytes) })
        }
        ZipBackupWriter.shared.write(sink: sink, contents: contents, createdAtEpochMillis: createdAt)
        return KotlinBridge.data(from: sink.bytes())
    }

    /// A valid full backup: the writer's own manifest + one CSV + the db +
    /// two attachments (one nested) — the layout validate must accept and
    /// stage extract. The manifest entry is NOT listed: `ZipBackupWriter`
    /// always emits it itself, so the fixture stays single-manifest.
    static func validBackupData() -> Data {
        makeZip(entries: [
            ("vehicles.csv", Data("id;name\n1;Audi\n2;BMW\n".utf8)),
            ("database/carcare.db", Data("SQLite fixture db bytes".utf8)),
            ("attachments/photo.jpg", Data([0x01, 0x02, 0x03])),
            ("attachments/docs/readme.txt", Data("hello".utf8)),
        ])
    }

    /// A python3 `zipfile`-built archive (deflate + stored entries, a UTF-8
    /// entry name) — the interop half of the round trip: whatever the other
    /// platform's zip tool writes must parse on iOS.
    static let pythonInteropBase64 = """
        UEsDBBQAAAAIAAAAIQCZgIjxXQAAAGcAAAANAAAAbWFuaWZlc3QuanNvbqtWSiwoULJSck4sAqJUj9ScgtQiJR2l4uSM1NzEsNSi4sz8PCUrQx2l5KLUxJLUFMcS14L85AzfzJyczGKghLmZsQEM6CilZeakAkWjlcpSMzKTgWy95OIypdhaAFBLAwQUAAAAAAAAACEAOdtn7hUAAAAVAAAADAAAAHZlaGljbGVzLmNzdmlkO25hbWUKMTtBdWRpCjI7Qk1XClBLAwQUAAAAAAAAACEARW8ROR0AAAAdAAAAEwAAAGRhdGFiYXNlL2NhcmNhcmUuZGJTUUxpdGUgZm9ybWF0IDMAZml4dHVyZS1ieXRlc1BLAwQUAAAICAAAACEAIE+S5hYAAAAUAAAAGAAAAGF0dGFjaG1lbnRzL9GE0L7RgtC+LmpwZ+sM8HPn5ZLiSkvMTtVNqixJLWZgBABQSwECFAMUAAAACAAAACEAmYCI8V0AAABnAAAADQAAAAAAAAAAAAAAgAEAAAAAbWFuaWZlc3QuanNvblBLAQIUAxQAAAAAAAAAIQA522fuFQAAABUAAAAMAAAAAAAAAAAAAACAAYgAAAB2ZWhpY2xlcy5jc3ZQSwECFAMUAAAAAAAAACEARW8ROR0AAAAdAAAAEwAAAAAAAAAAAAAAgAHHAAAAZGF0YWJhc2UvY2FyY2FyZS5kYlBLAQIUAxQAAAgIAAAAIQAgT5LmFgAAABQAAAAYAAAAAAAAAAAAAACAARUBAABhdHRhY2htZW50cy/RhNC+0YLQvi5qcGdQSwUGAAAAAAQABAD8AAAAYQEAAAAA
        """

    static func pythonInteropData() -> Data {
        Data(base64Encoded: pythonInteropBase64.replacingOccurrences(of: "\n", with: ""))!
    }
}

/// A minimal hand-rolled STORED-entry zip for the fixtures the production
/// writer cannot express: `ZipBackupWriter` ALWAYS emits `manifest.json`
/// first, but the invalid-reason fixtures need archives whose manifest is
/// absent, corrupt or foreign. CRC-32 is the standard reflected polynomial.
enum RawZip {
    static func crc32(_ data: Data) -> UInt32 {
        var crc: UInt32 = 0xFFFF_FFFF
        for byte in data {
            crc ^= UInt32(byte)
            for _ in 0..<8 {
                crc = (crc >> 1) ^ (0xEDB8_8320 & (crc & 1 == 1 ? 0xFFFF_FFFF : 0))
            }
        }
        return crc ^ 0xFFFF_FFFF
    }

    /// One zip with stored entries in the given order (no manifest added).
    static func make(entries: [(name: String, bytes: Data)]) -> Data {
        var out = Data()
        var directory = Data()
        for entry in entries {
            let nameBytes = Data(entry.name.utf8)
            let offset = UInt32(out.count)
            out.appendUInt32(0x0403_4B50) // local header
            out.appendUInt16(20) // version needed
            out.appendUInt16(0) // flags
            out.appendUInt16(0) // method: stored
            out.appendUInt16(0) // DOS time
            out.appendUInt16(0) // DOS date
            out.appendUInt32(crc32(entry.bytes))
            out.appendUInt32(UInt32(entry.bytes.count))
            out.appendUInt32(UInt32(entry.bytes.count))
            out.appendUInt16(UInt16(nameBytes.count))
            out.appendUInt16(0) // extra length
            out.append(nameBytes)
            out.append(entry.bytes)
            directory.appendUInt32(0x0201_4B50) // central header
            directory.appendUInt16(20) // version made by
            directory.appendUInt16(20) // version needed
            directory.appendUInt16(0) // flags
            directory.appendUInt16(0) // method
            directory.appendUInt16(0) // DOS time
            directory.appendUInt16(0) // DOS date
            directory.appendUInt32(crc32(entry.bytes))
            directory.appendUInt32(UInt32(entry.bytes.count))
            directory.appendUInt32(UInt32(entry.bytes.count))
            directory.appendUInt16(UInt16(nameBytes.count))
            directory.appendUInt16(0) // extra
            directory.appendUInt16(0) // comment
            directory.appendUInt16(0) // disk start
            directory.appendUInt16(0) // internal attrs
            directory.appendUInt32(0) // external attrs
            directory.appendUInt32(offset)
            directory.append(nameBytes)
        }
        let directoryOffset = UInt32(out.count)
        out.append(directory)
        out.appendUInt32(0x0605_4B50) // EOCD
        out.appendUInt16(0) // disk
        out.appendUInt16(0) // disk with directory
        out.appendUInt16(UInt16(entries.count))
        out.appendUInt16(UInt16(entries.count))
        out.appendUInt32(UInt32(directory.count))
        out.appendUInt32(directoryOffset)
        out.appendUInt16(0) // comment
        return out
    }

    /// The entryless archive: an EOCD with a zero count and nothing else —
    /// structurally valid, lists nothing (the not-a-zip classification input).
    static func endRecordOnly() -> Data {
        var out = Data()
        out.appendUInt32(0x0605_4B50)
        out.appendUInt16(0)
        out.appendUInt16(0)
        out.appendUInt16(0)
        out.appendUInt16(0)
        out.appendUInt32(0)
        out.appendUInt32(0)
        out.appendUInt16(0)
        return out
    }

    private static func appendUInt16(_ value: Int) -> Data { Data([UInt8(value & 0xFF), UInt8((value >> 8) & 0xFF)]) }

    private static func appendUInt16(_ value: UInt16) -> Data {
        Data([UInt8(value & 0xFF), UInt8(value >> 8)])
    }

    private static func appendUInt32(_ value: UInt32) -> Data {
        Data([UInt8(value & 0xFF), UInt8((value >> 8) & 0xFF), UInt8((value >> 16) & 0xFF), UInt8(value >> 24)])
    }
}

private extension Data {
    mutating func appendUInt16(_ value: UInt16) {
        append(contentsOf: [UInt8(value & 0xFF), UInt8(value >> 8)])
    }

    mutating func appendUInt32(_ value: UInt32) {
        append(contentsOf: [
            UInt8(value & 0xFF),
            UInt8((value >> 8) & 0xFF),
            UInt8((value >> 16) & 0xFF),
            UInt8(value >> 24),
        ])
    }
}

/// Tests for the K/N zip layer (`IosZipSink`/`IosZipReader`): the Swift-driven
/// round trip through the commonMain `ZipBackupWriter`, the python3 interop
/// fixture, and the guards the restore relies on (CRC, traversal, zip64).
struct BackupZipTests {

    // MARK: - Round trip (writer → reader)

    @Test("round trip: names in order, bytes and CRC survive writer → reader")
    func roundTrip() throws {
        let photo = Data([0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x01])
        let csv = Data("id;name\n1;Audi\n".utf8)
        let data = ZipFixtures.makeZip(entries: [
            ("vehicles.csv", csv),
            // UTF-8 non-ASCII entry name — the writer must flag and carry it.
            ("attachments/фото.jpg", photo),
        ])
        let reader = try IosZipReader(archive: KotlinBridge.bytes(from: data))
        // ZipBackupWriter always writes manifest.json first, before every
        // caller entry — the export's documented layout.
        #expect(reader.entries().map(\.name) == ["manifest.json", "vehicles.csv", "attachments/фото.jpg"])
        #expect(KotlinBridge.data(from: try reader.readEntry(name: "vehicles.csv")) == csv)
        #expect(KotlinBridge.data(from: try reader.readEntry(name: "attachments/фото.jpg")) == photo)
        // Central-directory metadata matches what was written.
        let entry = try #require(reader.entries().last)
        #expect(entry.crc32 != 0) // real payload CRC, not the zero placeholder
        #expect(Int(entry.uncompressedSize) == photo.count)
        #expect(entry.method == 8) // deflate, the writer's only method
    }

    @Test("round trip through a file: writeTo lands a fromFile-parseable archive")
    func fileRoundTrip() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("cch-zip-tests-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let target = directory.appendingPathComponent("round-trip.zip", isDirectory: false)
        let payload = Data("file round trip".utf8)

        let sink = IosZipSink(createdAtEpochMillis: 1_763_000_000_000)
        ZipBackupWriter.shared.write(
            sink: sink,
            contents: [NamedContent(name: "note.txt", open: { KotlinBridge.bytes(from: payload) })],
            createdAtEpochMillis: 1_763_000_000_000,
        )
        #expect(sink.writeTo(path: target.path))
        let reader = try IosZipReader.companion.fromFile(path: target.path)
        #expect(reader.entries().map(\.name) == ["manifest.json", "note.txt"])
        #expect(KotlinBridge.data(from: try reader.readEntry(name: "note.txt")) == payload)
    }

    @Test("an archive with zero entries parses and lists nothing (the not-a-zip input)")
    func entrylessArchiveParses() throws {
        // ZipBackupWriter cannot produce an entryless archive (it always
        // adds the manifest) — the raw EOCD-only blob can.
        let reader = try IosZipReader(archive: KotlinBridge.bytes(from: RawZip.endRecordOnly()))
        #expect(reader.entries().isEmpty)
    }

    // MARK: - Python3 interop fixture

    @Test("interop: a python3-zipfile archive (deflate + stored + UTF-8 name) parses byte-exact")
    func pythonInterop() throws {
        let reader = try IosZipReader(archive: KotlinBridge.bytes(from: ZipFixtures.pythonInteropData()))
        #expect(reader.entries().map(\.name) == [
            "manifest.json",
            "vehicles.csv",
            "database/carcare.db",
            "attachments/фото.jpg",
        ])
        // The CRCs python computed (from the fixture generation run) —
        // exact central-directory parse proof for both methods.
        #expect(reader.entries()[0].crc32 == 0xF188_8099) // deflate
        #expect(reader.entries()[1].crc32 == 0xEE67_DB39) // stored
        #expect(
            KotlinBridge.data(from: try reader.readEntry(name: "vehicles.csv"))
                == Data("id;name\n1;Audi\n2;BMW\n".utf8),
        )
        #expect(
            KotlinBridge.data(from: try reader.readEntry(name: "database/carcare.db"))
                == Data("SQLite format 3\u{00}fixture-bytes".utf8),
        )
        #expect(
            KotlinBridge.data(from: try reader.readEntry(name: "attachments/фото.jpg"))
                == Data([0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A])
                    + Data("fake-bytes".utf8) + Data([0x00, 0x01]),
        )
        let manifest = String(
            decoding: KotlinBridge.data(from: try reader.readEntry(name: "manifest.json")),
            as: UTF8.self,
        )
        #expect(manifest.contains("\"app\":\"CarCareHelper\""))
        #expect(manifest.contains("\"createdAtEpochMillis\":1763000000000"))
    }

    // MARK: - Guards

    @Test("a corrupted entry body fails the CRC check")
    func corruptBodyRejected() throws {
        // Raw STORED fixture: first local header is 30 bytes + the 5-byte
        // name → the body sits at offset 35 (no deflate short-circuit).
        var data = RawZip.make(entries: [("a.txt", Data("hello".utf8))])
        data[35] ^= 0xFF
        let reader = try IosZipReader(archive: KotlinBridge.bytes(from: data))
        #expect(throws: (any Error).self) {
            try reader.readEntry(name: "a.txt")
        }
    }

    @Test("zip64 markers are rejected at parse time")
    func zip64Rejected() throws {
        var blob = Data()
        func u16(_ value: Int) {
            blob.append(UInt8(value & 0xFF))
            blob.append(UInt8((value >> 8) & 0xFF))
        }
        func u32(_ value: UInt64) {
            for shift in stride(from: 0, to: 32, by: 8) {
                blob.append(UInt8((value >> shift) & 0xFF))
            }
        }
        u32(0x06054B50) // EOCD signature
        u16(0) // disk number
        u16(0) // disk with the directory
        u16(0xFFFF) // entries on this disk — the zip64 marker
        u16(0xFFFF) // total entries
        u32(0xFFFFFFFF) // directory size
        u32(0xFFFFFFFF) // directory offset
        u16(0) // comment length
        #expect(throws: (any Error).self) {
            try IosZipReader(archive: KotlinBridge.bytes(from: blob))
        }
    }

    @Test("non-zip bytes are rejected at parse time")
    func garbageRejected() throws {
        #expect(throws: (any Error).self) {
            try IosZipReader(archive: KotlinBridge.bytes(from: Data("this is not a zip archive".utf8)))
        }
    }

    @Test("readEntry rejects traversal names before any lookup")
    func unsafeReadRejected() throws {
        let reader = try IosZipReader(
            archive: KotlinBridge.bytes(from: ZipFixtures.makeZip(entries: [("a.txt", Data("x".utf8))])),
        )
        #expect(throws: (any Error).self) {
            try reader.readEntry(name: "../evil.txt")
        }
        // The Android guard, mirrored name for name: absolute paths,
        // backslashes and any `..` segment are unsafe; plain relatives pass.
        #expect(!IosZipReader.companion.isSafeEntryName(name: "../evil.txt"))
        #expect(!IosZipReader.companion.isSafeEntryName(name: "/etc/passwd"))
        #expect(!IosZipReader.companion.isSafeEntryName(name: "a\\b.txt"))
        #expect(!IosZipReader.companion.isSafeEntryName(name: "a/../../b.txt"))
        #expect(IosZipReader.companion.isSafeEntryName(name: "attachments/docs/x.jpg"))
        #expect(IosZipReader.companion.isSafeEntryName(name: "vehicles.csv"))
    }
}
