// meshsurvey-ble: a small Windows Bluetooth LE (and location) bridge for MeshSurvey Lite (Supreme Vermin Labs Community License 1.0, see LICENSE).
//
// Java on Windows has no Bluetooth LE API, so the desktop app starts this helper as a child
// process and talks to it over stdin/stdout, one text line per message. Only the Windows
// Runtime Bluetooth API (part of Windows 10/11) is used; there are no other dependencies.
// The C runtime is linked statically, so no Visual C++ redistributable is needed.
//
// The helper only moves Meshtastic phone-API bytes (ToRadio/FromRadio) or MeshCore companion frames.
// It never creates packets itself; all transmission rules stay in the app (RadioClient / A/B test controller).
//
// Commands (one per line, from the app):
//   adapter                     -> "adapter ok" | "adapter off" | "adapter none" | "adapter nole"
//   scan <seconds>              -> "dev <address> <rssi|-> <paired 0|1> <name>"... then "scan-done"
//                                  ("devmc ..." for radios advertising the Nordic UART service used by MeshCore)
//   pair <address> <pin|->      -> "paired" | "error pair <reason>". With "-" (PIN not known yet) and the radio asking for
//                                  one, emits "pin-request" and waits up to 75 s for "pin <digits>" or "pin-cancel" within
//                                  the same pairing attempt (radios in random-PIN mode show a new PIN for every attempt).
//                                  Pairing runs on its own thread so these answers can be read meanwhile.
//   pin <digits> / pin-cancel   -> answer to "pin-request" (ignored when nothing is waiting)
//   connect <address>           -> "connected <mtu> meshtastic|meshcore" | "error connect <reason>"
//                                  (Meshtastic service first; otherwise the Nordic UART service = MeshCore companion radio).
//                                  "error connect stalebond <reason>": Windows had this radio paired but the radio refused the
//                                  encrypted link, which is what a reflashed radio that forgot its pairing does (nRF52
//                                  MeshCore radios such as RAK boards wipe their pairings when flashed). The app may unpair
//                                  and pair again once.
//   unpair <address>            -> "unpaired" | "error unpair <reason>" (removes Windows' pairing with this radio)
//   tx <hex>                    -> "txdone" once the write finished, after "error tx <reason>" if it failed (protocol 2:
//                                  the app keeps at most one tx in this pipe, so STOP / RX-only can still drop the rest)
//   txr <id> <hex>              -> like tx, for a send that makes the radio transmit (protocol 3); <id> increases. If a
//                                  "cancel" with this id or higher arrived first: "txcancelled <id>" and no write, then "txdone"
//   cancel <id>                 -> (protocol 3) cancels every txr with this id or lower that has not started its write. Read
//                                  by the stdin thread and applied at once, even while the command thread is busy; no reply
//   disconnect                  -> "disconnected"
//   location                    -> "location started" then "pos <lat> <lon> <accuracy_m> <altitude_m> <epoch_ms> <source>"...
//                                  (source: 0 cellular, 1 satellite, 2 Wi-Fi, 3 IP address, 4 unknown, 5 default, 6 obfuscated)
//                                  | "error location <reason>"; "locstatus <n>" on status changes
//   location-stop               -> "location stopped"
//   awake on|off                -> "awake on|off": keeps Windows from sleeping while on (SetThreadExecutionState on the
//                                  command thread, which lives as long as the helper); the screen may still turn off
//   quit                        -> exits
// Unsolicited lines: "rx <hex>" (one FromRadio message), "lost" (link dropped),
//   "log <text>" (diagnostics), "error <where> <reason>".
// The helper exits when stdin closes, so it never outlives the app.

#include <windows.h>
#include <winrt/Windows.Foundation.h>
#include <winrt/Windows.Foundation.Collections.h>
#include <winrt/Windows.Devices.Bluetooth.h>
#include <winrt/Windows.Devices.Bluetooth.Advertisement.h>
#include <winrt/Windows.Devices.Bluetooth.GenericAttributeProfile.h>
#include <winrt/Windows.Devices.Enumeration.h>
#include <winrt/Windows.Devices.Geolocation.h>
#include <winrt/Windows.Devices.Radios.h>
#include <winrt/Windows.Storage.Streams.h>

#include <atomic>
#include <chrono>
#include <condition_variable>
#include <deque>
#include <functional>
#include <cstdio>
#include <cstdlib>
#include <iostream>
#include <map>
#include <memory>
#include <mutex>
#include <set>
#include <sstream>
#include <stdexcept>
#include <string>
#include <thread>
#include <vector>

using namespace winrt;
using namespace Windows::Foundation;
using namespace Windows::Devices::Bluetooth;
using namespace Windows::Devices::Bluetooth::Advertisement;
using namespace Windows::Devices::Bluetooth::GenericAttributeProfile;
using namespace Windows::Devices::Enumeration;
using namespace Windows::Devices::Geolocation;
using namespace Windows::Storage::Streams;

// Meshtastic BLE service and characteristics (same UUIDs as the Android app's BleLink).
static const guid SERVICE   { 0x6ba1b218, 0x15a8, 0x461f, { 0x9f, 0xa8, 0x5d, 0xca, 0xe2, 0x73, 0xea, 0xfd } };
static const guid TO_RADIO  { 0xf75c76d2, 0x129e, 0x4dad, { 0xa1, 0xdd, 0x78, 0x66, 0x12, 0x44, 0x01, 0xe7 } };
static const guid FROM_RADIO{ 0x2c55e69e, 0x4993, 0x11ed, { 0xb8, 0x78, 0x02, 0x42, 0xac, 0x12, 0x00, 0x02 } };
static const guid FROM_NUM  { 0xed9da18c, 0xa800, 0x4f66, { 0xa6, 0x70, 0xaa, 0x75, 0x47, 0xe3, 0x44, 0x53 } };
// Nordic UART service, used by MeshCore companion radios: the app writes frames to RX, the radio notifies frames on TX.
static const guid NUS_SERVICE{ 0x6e400001, 0xb5a3, 0xf393, { 0xe0, 0xa9, 0xe5, 0x0e, 0x24, 0xdc, 0xca, 0x9e } };
static const guid NUS_RX     { 0x6e400002, 0xb5a3, 0xf393, { 0xe0, 0xa9, 0xe5, 0x0e, 0x24, 0xdc, 0xca, 0x9e } };
static const guid NUS_TX     { 0x6e400003, 0xb5a3, 0xf393, { 0xe0, 0xa9, 0xe5, 0x0e, 0x24, 0xdc, 0xca, 0x9e } };

static std::mutex outMx;
static void emit(const std::string& line) {
    std::lock_guard<std::mutex> g(outMx);
    std::fwrite(line.data(), 1, line.size(), stdout);
    std::fputc('\n', stdout);
    std::fflush(stdout);
}

static std::string oneLine(std::string s) {
    for (auto& c : s) if (c == '\r' || c == '\n') c = ' ';
    return s;
}
static std::string err(const hresult_error& e) {
    std::ostringstream o;
    o << oneLine(to_string(e.message())) << " (0x" << std::hex << static_cast<uint32_t>(e.code()) << ")";
    return o.str();
}

static std::string toHex(const std::vector<uint8_t>& v) {
    static const char* d = "0123456789abcdef";
    std::string s; s.reserve(v.size() * 2);
    for (auto b : v) { s += d[b >> 4]; s += d[b & 15]; }
    return s;
}
static bool fromHex(const std::string& s, std::vector<uint8_t>& out) {
    if (s.size() % 2) return false;
    auto nib = [](char c) -> int {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        return -1;
    };
    out.clear();
    for (size_t i = 0; i < s.size(); i += 2) {
        int h = nib(s[i]), l = nib(s[i + 1]);
        if (h < 0 || l < 0) return false;
        out.push_back(static_cast<uint8_t>(h * 16 + l));
    }
    return true;
}

static std::string addrToString(uint64_t a) {
    char buf[18];
    std::snprintf(buf, sizeof buf, "%02X:%02X:%02X:%02X:%02X:%02X",
        (unsigned)(a >> 40) & 0xff, (unsigned)(a >> 32) & 0xff, (unsigned)(a >> 24) & 0xff,
        (unsigned)(a >> 16) & 0xff, (unsigned)(a >> 8) & 0xff, (unsigned)a & 0xff);
    return buf;
}
static bool parseAddr(const std::string& s, uint64_t& a) {
    a = 0; int n = 0;
    for (char c : s) {
        if (c == ':') continue;
        int v = (c >= '0' && c <= '9') ? c - '0' : (c >= 'a' && c <= 'f') ? c - 'a' + 10 : (c >= 'A' && c <= 'F') ? c - 'A' + 10 : -1;
        if (v < 0) return false;
        a = (a << 4) | (uint64_t)v; n++;
    }
    return n == 12;
}

static std::vector<uint8_t> bufferBytes(const IBuffer& b) {
    std::vector<uint8_t> v(b.Length());
    if (!v.empty()) DataReader::FromBuffer(b).ReadBytes(v);
    return v;
}
static IBuffer bytesBuffer(const std::vector<uint8_t>& v) {
    DataWriter w;
    w.WriteBytes(array_view<uint8_t const>(v.data(), v.data() + v.size()));
    return w.DetachBuffer();
}

// ---------------------------------------------------------------- connection state
static std::mutex gattMx;                   // serialises every GATT operation
static BluetoothLEDevice device{ nullptr };
static GattSession session{ nullptr };
static GattCharacteristic toRadio{ nullptr }, fromRadio{ nullptr }, fromNum{ nullptr }, nusTx{ nullptr };
static bool meshcore = false;                 // connected radio uses the Nordic UART service (MeshCore)
static bool writeNoResponse = false;
static event_token valueToken{}, statusToken{};
static std::atomic<bool> connected{ false };

static std::mutex drainMx;
static std::condition_variable drainCv;
static bool drainRequested = false;
static std::atomic<bool> quitting{ false };
// Protocol 3: highest txr id the app has cancelled (set by the stdin thread, checked right before each txr write).
static std::atomic<unsigned long long> cancelUpTo{ 0 };

static void requestDrain() {
    { std::lock_guard<std::mutex> g(drainMx); drainRequested = true; }
    drainCv.notify_one();
}

// Reads FromRadio until it returns an empty value. Runs on its own thread; woken by FromNum
// notifications, after each write, and every 2 s as a fallback poll.
static void drainLoop() {
    while (!quitting) {
        {
            std::unique_lock<std::mutex> lk(drainMx);
            drainCv.wait_for(lk, std::chrono::seconds(2), [] { return drainRequested || quitting.load(); });
            drainRequested = false;
        }
        if (quitting) break;
        if (!connected) continue;
        for (int i = 0; i < 1000 && connected && !quitting; i++) {   // bounded: a misbehaving device cannot spin us forever
            std::vector<uint8_t> v;
            try {
                std::lock_guard<std::mutex> g(gattMx);
                if (!fromRadio) break;
                auto r = fromRadio.ReadValueAsync(BluetoothCacheMode::Uncached).get();
                if (r.Status() != GattCommunicationStatus::Success) {
                    emit("error read status " + std::to_string((int)r.Status()) + " (if this persists, pair the radio: PIN on its screen, or 123456)");
                    break;
                }
                v = bufferBytes(r.Value());
            } catch (const hresult_error& e) { emit("error read " + err(e)); break; }
            if (v.empty()) break;
            emit("rx " + toHex(v));
        }
    }
}

static void closeDevice() {
    std::lock_guard<std::mutex> g(gattMx);
    connected = false;
    try {
        if (fromNum && valueToken.value) fromNum.ValueChanged(valueToken);
        if (nusTx && valueToken.value) nusTx.ValueChanged(valueToken);
        if (device && statusToken.value) device.ConnectionStatusChanged(statusToken);
    } catch (...) {}
    valueToken = {}; statusToken = {};
    toRadio = nullptr; fromRadio = nullptr; fromNum = nullptr; nusTx = nullptr;
    meshcore = false; writeNoResponse = false;
    if (session) { try { session.MaintainConnection(false); session.Close(); } catch (...) {} session = nullptr; }
    if (device) { try { device.Close(); } catch (...) {} device = nullptr; }
}

// Plain words for a failed Bluetooth request. "Unreachable" usually means the radio answered nobody: switched off, out of
// range, or busy with another phone or computer (a MeshCore radio takes one connection at a time).
static std::string gattStatus(GattCommunicationStatus st) {
    switch (st) {
        case GattCommunicationStatus::Unreachable:
            return "the radio did not answer (unreachable): it may be connected to a phone or another computer (MeshCore radios take "
                   "one connection at a time; close the MeshCore app or turn that phone's Bluetooth off), switched off, or out of range";
        case GattCommunicationStatus::AccessDenied: return "the radio refused access (status 3, usually a pairing problem)";
        case GattCommunicationStatus::ProtocolError: return "Bluetooth protocol error (status 2, usually a pairing problem)";
        default: return "status " + std::to_string((int)st);
    }
}

// Waits for a WinRT async operation, but never forever: a radio that stops answering (or Windows waiting for a pairing
// that never comes) must turn into an error message, not a helper stuck in "connecting".
template <typename Op> static auto waitOp(Op const& op, int seconds, const char* what) {
    if (op.wait_for(std::chrono::seconds(seconds)) != AsyncStatus::Completed) {
        if (op.Status() == AsyncStatus::Started) { try { op.Cancel(); } catch (...) {} throw std::runtime_error(std::string(what) + " timed out after " + std::to_string(seconds) + " s"); }
    }
    return op.GetResults();   // throws hresult_error if the operation failed
}

// ---------------------------------------------------------------- commands
static void cmdAdapter() {
    try {
        auto a = BluetoothAdapter::GetDefaultAsync().get();
        if (!a) { emit("adapter none"); return; }
        if (!a.IsLowEnergySupported()) { emit("adapter nole"); return; }
        auto r = a.GetRadioAsync().get();
        emit(r && r.State() == Windows::Devices::Radios::RadioState::On ? "adapter ok" : "adapter off");
    } catch (const hresult_error& e) { emit("error adapter " + err(e)); }
}

struct ScanState {
    std::mutex m;
    std::set<uint64_t> mesh;                 // addresses that advertised the Meshtastic service
    std::set<uint64_t> mc;                   // addresses that advertised the Nordic UART service (MeshCore)
    std::map<uint64_t, std::string> names;
    std::map<uint64_t, int16_t> rssi;
};

static void cmdScan(int seconds) {
    if (seconds < 1) seconds = 1;
    if (seconds > 30) seconds = 30;
    // Shared, so a late advertisement callback after Stop() never touches freed memory.
    auto st = std::make_shared<ScanState>();
    try {
        BluetoothLEAdvertisementWatcher w;
        w.ScanningMode(BluetoothLEScanningMode::Active);
        auto tok = w.Received([st](const BluetoothLEAdvertisementWatcher&, const BluetoothLEAdvertisementReceivedEventArgs& a) {
            std::lock_guard<std::mutex> g(st->m);
            uint64_t addr = a.BluetoothAddress();
            for (const auto& u : a.Advertisement().ServiceUuids()) {
                if (u == SERVICE) st->mesh.insert(addr);
                if (u == NUS_SERVICE) st->mc.insert(addr);
            }
            auto n = to_string(a.Advertisement().LocalName());
            if (!n.empty()) st->names[addr] = oneLine(n);
            st->rssi[addr] = a.RawSignalStrengthInDBm();
        });
        w.Start();
        std::this_thread::sleep_for(std::chrono::seconds(seconds));
        w.Stop();
        w.Received(tok);
    } catch (const hresult_error& e) { emit("error scan " + err(e)); }

    std::set<uint64_t> reported;
    {
        std::lock_guard<std::mutex> g(st->m);
        for (auto addr : st->mesh) {
            emit("dev " + addrToString(addr) + " " + std::to_string(st->rssi[addr]) + " 0 " +
                 (st->names.count(addr) ? st->names[addr] : std::string("Meshtastic")));
            reported.insert(addr);
        }
        for (auto addr : st->mc) {
            if (reported.count(addr)) continue;
            emit("devmc " + addrToString(addr) + " " + std::to_string(st->rssi[addr]) + " 0 " +
                 (st->names.count(addr) ? st->names[addr] : std::string("MeshCore")));
            reported.insert(addr);
        }
    }
    // Paired devices too: a node that is already connected elsewhere may not be advertising.
    try {
        auto list = DeviceInformation::FindAllAsync(BluetoothLEDevice::GetDeviceSelectorFromPairingState(true)).get();
        for (const auto& di : list) {
            auto dev = BluetoothLEDevice::FromIdAsync(di.Id()).get();
            if (!dev) continue;
            uint64_t addr = dev.BluetoothAddress();
            if (reported.count(addr)) continue;
            emit("dev " + addrToString(addr) + " - 1 " + oneLine(to_string(di.Name())));
            dev.Close();
        }
    } catch (const hresult_error& e) { emit("log paired-device listing failed: " + err(e)); }
    emit("scan-done");
}

// PIN typed by the user while a pairing attempt waits (see cmdPair)
static std::mutex pinMx;
static std::condition_variable pinCv;
static std::string pinValue;
static bool pinAnswered = false;
static bool pinWaiting = false;

static void answerPin(const std::string& p) {
    { std::lock_guard<std::mutex> g(pinMx); if (!pinWaiting) return; pinValue = p; pinAnswered = true; }
    pinCv.notify_all();
}

static void cmdPair(uint64_t addr, const std::string& pin) {
    try {
        auto dev = waitOp(BluetoothLEDevice::FromBluetoothAddressAsync(addr), 15, "finding the device");
        if (!dev) { emit("error pair device not found (is it switched on and in range?)"); return; }
        auto pairing = dev.DeviceInformation().Pairing();
        if (pairing.IsPaired()) { emit("paired"); dev.Close(); return; }
        auto custom = pairing.Custom();
        hstring hpin = pin == "-" ? hstring() : to_hstring(pin);
        auto token = custom.PairingRequested([hpin](const DeviceInformationCustomPairing&, const DevicePairingRequestedEventArgs& a) {
            if (a.PairingKind() != DevicePairingKinds::ProvidePin) { a.Accept(); return; }
            if (!hpin.empty()) { a.Accept(hpin); return; }
            // PIN not known: ask the app and keep this attempt open (a new attempt would make the radio show a new PIN)
            auto deferral = a.GetDeferral();
            std::string typed;
            {
                std::unique_lock<std::mutex> lk(pinMx);
                pinValue.clear(); pinAnswered = false; pinWaiting = true;
                lk.unlock();
                emit("pin-request");
                lk.lock();
                pinCv.wait_for(lk, std::chrono::seconds(75), [] { return pinAnswered; });
                if (pinAnswered) typed = pinValue;
                pinWaiting = false;
            }
            if (!typed.empty()) a.Accept(to_hstring(typed));
            deferral.Complete();
        });
        auto res = waitOp(custom.PairAsync(DevicePairingKinds::ConfirmOnly | DevicePairingKinds::ProvidePin,
                                    DevicePairingProtectionLevel::Encryption), 100, "pairing");
        custom.PairingRequested(token);
        auto st = res.Status();
        if (st == DevicePairingResultStatus::Paired || st == DevicePairingResultStatus::AlreadyPaired) emit("paired");
        else emit("error pair status " + std::to_string((int)st) + " (wrong PIN, or the radio rejected pairing)");
        dev.Close();
    } catch (const hresult_error& e) { emit("error pair " + err(e)); }
    catch (const std::exception& e) { emit(std::string("error pair ") + e.what()); }
}

static GattCharacteristic findChar(const GattDeviceService& s, const guid& id) {
    auto r = waitOp(s.GetCharacteristicsForUuidAsync(id, BluetoothCacheMode::Uncached), 15, "reading characteristics");
    if (r.Status() != GattCommunicationStatus::Success || r.Characteristics().Size() == 0) return nullptr;
    return r.Characteristics().GetAt(0);
}

// MeshCore only: wait (bounded) for the GATT session to report Active before any MeshCore service request, and log it.
// Bleak notes the session may only become active once something is requested, so a session that stays inactive is
// logged and the connection continues rather than failing here.
static void mcWaitSessionActive(const std::function<std::string()>& at) {
    if (!session) { emit("log meshcore: no GATT session object (" + at() + ")"); return; }
    auto deadline = std::chrono::steady_clock::now() + std::chrono::seconds(10);
    while (session.SessionStatus() != GattSessionStatus::Active && std::chrono::steady_clock::now() < deadline)
        std::this_thread::sleep_for(std::chrono::milliseconds(50));
    bool active = session.SessionStatus() == GattSessionStatus::Active;
    emit(std::string("log meshcore: session ") + (active ? "active" : "not active after 10 s, continuing") + " (" + at() + "), link " +
         (device.ConnectionStatus() == BluetoothConnectionStatus::Connected ? "connected" : "not connected") +
         ", max PDU " + std::to_string(session.MaxPduSize()));
}

// MeshCore only: one GetCharacteristicsAsync on the Nordic UART service (cached first, uncached only if that finds
// nothing or does not finish), as Bleak's Windows backend reads all characteristics of a service in one call, instead of
// one uncached lookup per UUID (which hung on a RAK4631 while Bleak connected to it).
static void mcFindNusChars(const GattDeviceService& svc, const std::function<std::string()>& at) {
    for (auto mode : { BluetoothCacheMode::Cached, BluetoothCacheMode::Uncached }) {
        const char* name = mode == BluetoothCacheMode::Cached ? "cached" : "uncached";
        try {
            auto r = waitOp(svc.GetCharacteristicsAsync(mode), 15, (std::string("reading characteristics (") + name + ")").c_str());
            uint32_t n = r.Status() == GattCommunicationStatus::Success ? r.Characteristics().Size() : 0;
            for (uint32_t i = 0; i < n; i++) {
                auto c = r.Characteristics().GetAt(i);
                if (c.Uuid() == NUS_RX) toRadio = c;
                else if (c.Uuid() == NUS_TX) nusTx = c;
            }
            emit(std::string("log meshcore: characteristics (") + name + "): status " + std::to_string((int)r.Status()) + ", " + std::to_string(n) +
                 " found, RX " + (toRadio ? "yes" : "no") + ", TX " + (nusTx ? "yes" : "no") + " (" + at() + ")");
        } catch (const std::runtime_error& e) {
            emit(std::string("log meshcore: ") + e.what() + " (" + at() + ")");
        }
        if (toRadio && nusTx) return;
        toRadio = nullptr; nusTx = nullptr;
    }
}

static void cmdUnpair(uint64_t addr) {
    closeDevice();
    try {
        auto dev = waitOp(BluetoothLEDevice::FromBluetoothAddressAsync(addr), 15, "finding the device");
        if (!dev) { emit("error unpair device not found"); return; }
        auto pairing = dev.DeviceInformation().Pairing();
        if (!pairing.IsPaired()) { emit("unpaired"); dev.Close(); return; }
        auto r = waitOp(pairing.UnpairAsync(), 20, "removing the pairing");
        auto st = r.Status();
        dev.Close();
        if (st == DeviceUnpairingResultStatus::Unpaired || st == DeviceUnpairingResultStatus::AlreadyUnpaired) emit("unpaired");
        else emit("error unpair status " + std::to_string((int)st));
    } catch (const hresult_error& e) { emit("error unpair " + err(e)); }
    catch (const std::exception& e) { emit(std::string("error unpair ") + e.what()); }
}

static void cmdConnect(uint64_t addr) {
    closeDevice();
    std::string fail;
    uint32_t mtu = 0;
    // Elapsed times of the shared steps; recorded only, and logged once the radio turns out to be MeshCore.
    const auto t0 = std::chrono::steady_clock::now();
    auto elapsed = [t0] { return std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - t0).count(); };
    std::function<std::string()> at = [elapsed] { return std::to_string(elapsed()) + " ms"; };
    long long tFound = -1, tSession = -1, tMtLookup = -1;
    bool pairedAtStart = false;
    try {
        std::lock_guard<std::mutex> g(gattMx);
        emit("log connect: looking for the device");
        device = waitOp(BluetoothLEDevice::FromBluetoothAddressAsync(addr), 15, "finding the device");
        if (!device) fail = "device not found (is it switched on and in range?)";
        if (fail.empty()) {
            tFound = elapsed(); pairedAtStart = device.DeviceInformation().Pairing().IsPaired();
            emit(std::string("log connect: device found (") + (device.DeviceInformation().Pairing().IsPaired() ? "paired" : "not paired") + "); opening session");
            session = waitOp(GattSession::FromDeviceIdAsync(device.BluetoothDeviceId()), 15, "opening the Bluetooth session");
            if (session) { session.MaintainConnection(true); mtu = session.MaxPduSize(); }
            tSession = elapsed();
            emit("log connect: reading services");
            auto sr = waitOp(device.GetGattServicesForUuidAsync(SERVICE, BluetoothCacheMode::Uncached), 20, "reading services");
            tMtLookup = elapsed();
            if (sr.Status() != GattCommunicationStatus::Success) fail = "could not read services: " + gattStatus(sr.Status());
            else if (sr.Services().Size() == 0) {
                emit("log meshcore: device found at " + std::to_string(tFound) + " ms (" + (pairedAtStart ? "paired" : "not paired") +
                     "), session opened at " + std::to_string(tSession) + " ms, no Meshtastic service at " + std::to_string(tMtLookup) + " ms");
                mcWaitSessionActive(at);
                auto nr = waitOp(device.GetGattServicesForUuidAsync(NUS_SERVICE, BluetoothCacheMode::Uncached), 20, "reading services");
                if (nr.Status() != GattCommunicationStatus::Success) fail = "could not read services: " + gattStatus(nr.Status());
                else if (nr.Services().Size() == 0) fail = "not a Meshtastic or MeshCore radio (neither service found)";
                else {
                    emit("log meshcore: Nordic UART service found (" + at() + ")");
                    auto svc = nr.Services().GetAt(0);
                    mcFindNusChars(svc, at);
                    if (!toRadio || !nusTx) fail = "MeshCore (Nordic UART) characteristics missing or not readable (see log)";
                    else {
                        meshcore = true;
                        auto props = toRadio.CharacteristicProperties();
                        writeNoResponse = (props & GattCharacteristicProperties::Write) != GattCharacteristicProperties::Write;
                    }
                }
            }
            else {
                auto svc = sr.Services().GetAt(0);
                toRadio = findChar(svc, TO_RADIO);
                fromRadio = findChar(svc, FROM_RADIO);
                fromNum = findChar(svc, FROM_NUM);
                if (!toRadio || !fromRadio || !fromNum) fail = "Meshtastic characteristics missing";
            }
        }
        if (fail.empty() && meshcore) {
            emit("log connect: MeshCore radio; subscribing");
            // MeshCore radios only accept an encrypted, PIN-paired link here, so this is where a broken pairing shows.
            GattCommunicationStatus st = GattCommunicationStatus::Unreachable;
            std::string why;
            try {
                st = waitOp(nusTx.WriteClientCharacteristicConfigurationDescriptorAsync(GattClientCharacteristicConfigurationDescriptorValue::Notify), 20,
                            "subscribing (the radio may need pairing: PIN on its screen, or 123456)");
                if (st != GattCommunicationStatus::Success) why = gattStatus(st);
            } catch (const hresult_error& e) { why = err(e); }
            catch (const std::exception& e) { why = e.what(); }
            emit("log meshcore: subscribe " + (why.empty() ? std::string("ok") : why) + " (" + at() + ", " + (pairedAtStart ? "paired" : "not paired") + " at start)");
            if (!why.empty()) {
                // Windows sent its stored pairing keys and the radio refused them: the radio forgot the pairing (reflashed or
                // its pairings were cleared). Only a new pairing fixes this; the app may unpair and pair again once.
                fail = pairedAtStart ? "stalebond could not subscribe to the radio: " + why
                                     : "could not subscribe to the radio: " + why + "; pair it first (PIN on its screen, or 123456)";
            }
            else {
                emit("log meshcore: subscribed (" + at() + ")");
                // Each notification is one MeshCore companion frame.
                valueToken = nusTx.ValueChanged([](const GattCharacteristic&, const GattValueChangedEventArgs& a) {
                    emit("rx " + toHex(bufferBytes(a.CharacteristicValue())));
                });
                statusToken = device.ConnectionStatusChanged([](const BluetoothLEDevice& d, const IInspectable&) {
                    if (d.ConnectionStatus() == BluetoothConnectionStatus::Disconnected && connected.exchange(false)) emit("lost");
                });
                connected = true;
            }
        }
        else if (fail.empty()) {
            auto st = waitOp(fromNum.WriteClientCharacteristicConfigurationDescriptorAsync(GattClientCharacteristicConfigurationDescriptorValue::Notify), 20, "subscribing");
            if (st != GattCommunicationStatus::Success)
                emit("log could not subscribe to notifications (status " + std::to_string((int)st) + "); polling instead");
            valueToken = fromNum.ValueChanged([](const GattCharacteristic&, const GattValueChangedEventArgs&) { requestDrain(); });
            statusToken = device.ConnectionStatusChanged([](const BluetoothLEDevice& d, const IInspectable&) {
                if (d.ConnectionStatus() == BluetoothConnectionStatus::Disconnected && connected.exchange(false)) emit("lost");
            });
            connected = true;
        }
    } catch (const hresult_error& e) { fail = err(e); }
    catch (const std::exception& e) { fail = e.what(); }
    if (!fail.empty()) { closeDevice(); emit("error connect " + fail); return; }
    emit("connected " + std::to_string(mtu) + (meshcore ? " meshcore" : " meshtastic"));
}

static void cmdTx(const std::string& hex, unsigned long long txrId = 0) {
    std::vector<uint8_t> v;
    if (!fromHex(hex, v)) { emit("error tx bad hex"); return; }
    try {
        std::lock_guard<std::mutex> g(gattMx);
        // last check before the write: a STOP that arrived while this command waited cancels it (protocol 3)
        if (txrId != 0 && txrId <= cancelUpTo.load()) { emit("txcancelled " + std::to_string(txrId)); return; }
        if (!connected || !toRadio) { emit("error tx not connected"); return; }
        auto r = toRadio.WriteValueWithResultAsync(bytesBuffer(v), writeNoResponse ? GattWriteOption::WriteWithoutResponse : GattWriteOption::WriteWithResponse).get();
        if (r.Status() != GattCommunicationStatus::Success) {
            emit("error tx status " + std::to_string((int)r.Status()) + " (if this persists, pair the radio)");
            return;
        }
    } catch (const hresult_error& e) { emit("error tx " + err(e)); return; }
    if (!meshcore) requestDrain();   // the radio usually has data for us after a write (e.g. the config download)
}

// ---------------------------------------------------------------- Windows location service
static Geolocator geo{ nullptr };
static event_token geoPosToken{}, geoStatusToken{};

static void cmdLocationStop() {
    if (geo) {
        try { geo.PositionChanged(geoPosToken); geo.StatusChanged(geoStatusToken); } catch (...) {}
        geo = nullptr;
    }
    geoPosToken = {}; geoStatusToken = {};
}

static void cmdLocation() {
    cmdLocationStop();
    try {
        auto access = Geolocator::RequestAccessAsync().get();
        if (access != GeolocationAccessStatus::Allowed) {
            emit("error location access denied: turn on Location services and 'Let desktop apps access your location' "
                 "in Windows Settings > Privacy & security > Location");
            return;
        }
        geo = Geolocator();
        geo.DesiredAccuracy(PositionAccuracy::High);
        geo.ReportInterval(1000);
        geoStatusToken = geo.StatusChanged([](const Geolocator&, const StatusChangedEventArgs& a) {
            emit("locstatus " + std::to_string((int)a.Status()));
        });
        geoPosToken = geo.PositionChanged([](const Geolocator&, const PositionChangedEventArgs& a) {
            try {
                auto c = a.Position().Coordinate();
                auto p = c.Point().Position();
                long long ms = std::chrono::duration_cast<std::chrono::milliseconds>(winrt::clock::to_sys(c.Timestamp()).time_since_epoch()).count();
                char buf[200];
                std::snprintf(buf, sizeof buf, "pos %.7f %.7f %.1f %.1f %lld %d", p.Latitude, p.Longitude, c.Accuracy(), p.Altitude, ms, (int)c.PositionSource());
                emit(buf);
            } catch (const hresult_error& e) { emit("error location " + err(e)); }
        });
        emit("location started");
    } catch (const hresult_error& e) { emit("error location " + err(e)); }
}

static std::thread pairThread;

// stdin is read on its own thread (protocol 3): "cancel" is applied at once, every other command waits for the command thread
static std::mutex cmdMx;
static std::condition_variable cmdCv;
static std::deque<std::string> cmdQueue;

static void stdinLoop() {
    std::string line;
    while (std::getline(std::cin, line)) {
        if (!line.empty() && line.back() == '\r') line.pop_back();
        if (line.rfind("cancel ", 0) == 0) {
            unsigned long long id = 0;
            try { id = std::stoull(line.substr(7)); } catch (...) { continue; }
            unsigned long long cur = cancelUpTo.load();
            while (id > cur && !cancelUpTo.compare_exchange_weak(cur, id)) {}
            continue;
        }
        { std::lock_guard<std::mutex> g(cmdMx); cmdQueue.push_back(line); }
        cmdCv.notify_one();
    }
    { std::lock_guard<std::mutex> g(cmdMx); cmdQueue.push_back("quit"); }   // stdin closed: the app is gone
    cmdCv.notify_one();
}

static std::string nextCommand() {
    std::unique_lock<std::mutex> lk(cmdMx);
    cmdCv.wait(lk, [] { return !cmdQueue.empty(); });
    std::string l = cmdQueue.front(); cmdQueue.pop_front();
    return l;
}

int main() {
    init_apartment(apartment_type::multi_threaded);
    std::thread drainer(drainLoop);
    emit("ready meshsurvey-ble 3");                 // protocol 3: txdone after every tx/txr; txr can be cancelled
    std::thread(stdinLoop).detach();                // blocked in getline at exit; the process ends with it
    while (true) {
        std::string line = nextCommand();
        std::istringstream in(line);
        std::string cmd; in >> cmd;
        if (cmd == "adapter") cmdAdapter();
        else if (cmd == "scan") { int s = 5; in >> s; cmdScan(s); }
        else if (cmd == "pair") {
            std::string a, pin; in >> a >> pin; uint64_t addr;
            if (pin.empty()) pin = "-";
            if (!parseAddr(a, addr)) emit("error pair bad address");
            else {
                // on its own thread, so "pin" answers can be read while Windows waits for one
                if (pairThread.joinable()) pairThread.join();
                pairThread = std::thread([addr, pin] { init_apartment(apartment_type::multi_threaded); cmdPair(addr, pin); });
            }
        }
        else if (cmd == "pin") {
            std::string p; in >> p;
            std::string digits; for (char c : p) if (c >= '0' && c <= '9') digits += c;
            answerPin(digits);
        }
        else if (cmd == "pin-cancel") answerPin("");
        else if (cmd == "connect") {
            std::string a; in >> a; uint64_t addr;
            if (!parseAddr(a, addr)) emit("error connect bad address"); else cmdConnect(addr);
        }
        else if (cmd == "unpair") {
            std::string a; in >> a; uint64_t addr;
            if (!parseAddr(a, addr)) emit("error unpair bad address"); else cmdUnpair(addr);
        }
        else if (cmd == "tx") { std::string h; in >> h; cmdTx(h); emit("txdone"); }
        else if (cmd == "txr") { unsigned long long id = 0; std::string h; in >> id >> h; cmdTx(h, id == 0 ? ~0ULL : id); emit("txdone"); }
        else if (cmd == "disconnect") { closeDevice(); emit("disconnected"); }
        else if (cmd == "location") cmdLocation();
        else if (cmd == "awake") {
            std::string v; in >> v;
            SetThreadExecutionState(v == "on" ? (ES_CONTINUOUS | ES_SYSTEM_REQUIRED) : ES_CONTINUOUS);
            emit(std::string("awake ") + (v == "on" ? "on" : "off"));
        }
        else if (cmd == "location-stop") { cmdLocationStop(); emit("location stopped"); }
        else if (cmd == "quit") break;
        else if (!cmd.empty()) emit("error unknown command " + cmd);
    }
    quitting = true;
    answerPin("");                                  // a pairing still waiting for a PIN gives up
    if (pairThread.joinable()) pairThread.join();
    cmdLocationStop();
    drainCv.notify_all();
    closeDevice();
    drainer.join();
    std::fflush(stdout);
    std::_Exit(0);      // the stdin thread may still be blocked in getline: skip static teardown rather than race it
}
