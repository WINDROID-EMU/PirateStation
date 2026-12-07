// SPDX-License-Identifier: CC-BY-NC-ND-4.0

#include "netplay_session.h"

#include "recomp_net/lan_beacon.h"
#include "recomp_net/recomp_net.h"

#include <algorithm>
#include <cerrno>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstring>

#include <zlib.h>

#if !defined(_WIN32)
#include <arpa/inet.h>
#include <netdb.h>
#include <netinet/in.h>
#include <poll.h>
#include <sys/socket.h>
#include <unistd.h>
#endif

#ifdef __ANDROID__
#include <android/log.h>
#define NETPLAY_LOGI(...) __android_log_print(ANDROID_LOG_INFO, "PirateNetplay", __VA_ARGS__)
#define NETPLAY_LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "PirateNetplay", __VA_ARGS__)
#else
#define NETPLAY_LOGI(...) ((void)0)
#define NETPLAY_LOGE(...) ((void)0)
#endif

namespace AndroidNetplay {

namespace {

constexpr std::uint32_t kStateSyncMagic = 0x50535354u; // "PSST"

bool SendAll(int fd, const void* data, std::size_t size)
{
  const auto* ptr = static_cast<const std::uint8_t*>(data);
  std::size_t sent = 0;
  while (sent < size)
  {
    const ssize_t n = ::send(fd, ptr + sent, size - sent, 0);
    if (n <= 0)
    {
      if (n < 0 && errno == EINTR)
        continue;
      return false;
    }
    sent += static_cast<std::size_t>(n);
  }
  return true;
}

bool RecvAll(int fd, void* data, std::size_t size)
{
  auto* ptr = static_cast<std::uint8_t*>(data);
  std::size_t got = 0;
  while (got < size)
  {
    const ssize_t n = ::recv(fd, ptr + got, size - got, 0);
    if (n <= 0)
    {
      if (n < 0 && errno == EINTR)
        continue;
      return false;
    }
    got += static_cast<std::size_t>(n);
  }
  return true;
}

bool ParseHostPort(const std::string& endpoint, std::string* out_host, std::uint16_t* out_port)
{
  const auto colon = endpoint.rfind(':');
  if (colon == std::string::npos || colon == 0 || colon + 1 >= endpoint.size())
    return false;
  *out_host = endpoint.substr(0, colon);
  const long port = std::strtol(endpoint.substr(colon + 1).c_str(), nullptr, 10);
  if (port <= 0 || port >= 65535)
    return false;
  *out_port = static_cast<std::uint16_t>(port);
  return true;
}

} // namespace

NetplaySession& NetplaySession::Get()
{
  static NetplaySession session;
  return session;
}

NetplaySession::~NetplaySession()
{
  Leave();
}

void NetplaySession::SampleLocal(std::uint32_t tick, RNetInputSample* out, void* context)
{
  if (!out)
    return;

  const auto* self = static_cast<const NetplaySession*>(context);
  const NetplayPadState pad = self ? self->m_local_pad : NetplayPadState{};

  std::memset(out, 0, sizeof(*out));
  out->tick = tick;
  out->size = 8;
  out->bytes[0] = static_cast<std::uint8_t>(pad.buttons & 0xFFu);
  out->bytes[1] = static_cast<std::uint8_t>((pad.buttons >> 8) & 0xFFu);
  out->bytes[2] = 0;
  out->bytes[3] = 0;
  out->bytes[4] = pad.axes[0];
  out->bytes[5] = pad.axes[1];
  out->bytes[6] = pad.axes[2];
  out->bytes[7] = pad.axes[3];
  out->valid = 1;
}

void NetplaySession::Publish(std::uint32_t tick, const RNetInputSample* by_slot, int slots,
                             void* context)
{
  auto* self = static_cast<NetplaySession*>(context);
  if (!self)
    return;

  for (int slot = 0; slot < 2; ++slot)
  {
    NetplayPadState decoded{};
    if (by_slot && slot < slots && by_slot[slot].valid && by_slot[slot].size >= 8)
    {
      const auto* b = by_slot[slot].bytes;
      decoded.buttons = static_cast<std::uint16_t>(b[0]) | (static_cast<std::uint16_t>(b[1]) << 8);
      decoded.axes[0] = b[4];
      decoded.axes[1] = b[5];
      decoded.axes[2] = b[6];
      decoded.axes[3] = b[7];
    }
    self->m_resolved_pads[static_cast<std::size_t>(slot)] = decoded;
  }

  self->m_last_published_tick = tick;
  self->m_published_frames++;
}

bool NetplaySession::StartHost(std::uint16_t port, std::uint8_t input_delay, std::uint32_t session_id)
{
  StopSyncThreadsLocked();
  std::lock_guard lock(m_mutex);
  LeaveLocked();

  const std::uint32_t resolved_id = (session_id != 0) ? session_id : kDefaultSessionId;

  RNetConfig config;
  rnet_config_init_defaults(&config);
  config.local_slot = 0;
  config.input_delay = std::clamp<std::uint8_t>(input_delay, 2, 20);
  config.session_id = resolved_id;

  RNetHostVTable host{};
  host.sample_local = &SampleLocal;
  host.publish = &Publish;
  host.ctx = this;

  m_session = rnet_session_create(&config, &host);
  if (!m_session)
  {
    m_last_error = "rnet_session_create failed";
    NETPLAY_LOGE("StartHost failed: rnet_session_create returned null");
    return false;
  }

  char bind[64];
  std::snprintf(bind, sizeof(bind), "0.0.0.0:%u", static_cast<unsigned>(port));
  if (rnet_session_start_lan(m_session, bind, nullptr) != 0)
  {
    const int err = errno;
    m_last_error = std::string("Could not bind LAN UDP socket: ") + std::strerror(err);
    NETPLAY_LOGE("StartHost failed on %s (errno=%d: %s)", bind, err, std::strerror(err));
    rnet_session_destroy(m_session);
    m_session = nullptr;
    return false;
  }

  NETPLAY_LOGI("StartHost ok bind=%s delay=%u session_id=0x%08x", bind,
               static_cast<unsigned>(config.input_delay), resolved_id);

  m_role = "host";
  m_last_error.clear();
  m_session_id = resolved_id;
  m_frame_in_flight = false;
  m_core_frame = 0;
  m_last_published_tick = 0;
  m_published_frames = 0;
  m_local_pad = NetplayPadState{};
  m_resolved_pads.fill(NetplayPadState{});
  m_need_host_snapshot = true;
  m_host_raw_size = 0;
  m_host_compressed_state.clear();
  m_guest_sync_in_progress = false;
  m_guest_has_pending_state = false;
  m_guest_state_loaded = false;
  m_guest_raw_state.clear();
  m_sync_status = "waiting_snapshot";
  m_sync_stop.store(false);
  if (port > 0 && port < 65535)
    m_sync_thread = std::thread(&NetplaySession::HostStateServerLoop, this, static_cast<std::uint16_t>(port + 1));
  return true;
}

bool NetplaySession::JoinHost(const std::string& endpoint, std::uint16_t bind_port, std::uint8_t input_delay,
                              std::uint32_t session_id)
{
  StopSyncThreadsLocked();
  std::lock_guard lock(m_mutex);
  LeaveLocked();

  const std::uint32_t resolved_id = (session_id != 0) ? session_id : kDefaultSessionId;

  RNetConfig config;
  rnet_config_init_defaults(&config);
  config.local_slot = 1;
  config.input_delay = std::clamp<std::uint8_t>(input_delay, 2, 20);
  config.session_id = resolved_id;

  RNetHostVTable host{};
  host.sample_local = &SampleLocal;
  host.publish = &Publish;
  host.ctx = this;

  m_session = rnet_session_create(&config, &host);
  if (!m_session)
  {
    m_last_error = "rnet_session_create failed";
    NETPLAY_LOGE("JoinHost failed: rnet_session_create returned null");
    return false;
  }

  char bind[64];
  std::snprintf(bind, sizeof(bind), "0.0.0.0:%u", static_cast<unsigned>(bind_port));
  if (rnet_session_start_lan(m_session, bind, endpoint.c_str()) != 0)
  {
    const int err = errno;
    m_last_error = std::string("Could not open LAN UDP session: ") + std::strerror(err);
    NETPLAY_LOGE("JoinHost failed bind=%s endpoint=%s (errno=%d: %s)", bind, endpoint.c_str(), err,
                 std::strerror(err));
    rnet_session_destroy(m_session);
    m_session = nullptr;
    return false;
  }

  NETPLAY_LOGI("JoinHost ok bind=%s endpoint=%s delay=%u session_id=0x%08x", bind, endpoint.c_str(),
               static_cast<unsigned>(config.input_delay), resolved_id);

  m_role = "guest";
  m_last_error.clear();
  m_session_id = resolved_id;
  m_frame_in_flight = false;
  m_core_frame = 0;
  m_last_published_tick = 0;
  m_published_frames = 0;
  m_local_pad = NetplayPadState{};
  m_resolved_pads.fill(NetplayPadState{});
  m_need_host_snapshot = false;
  m_host_raw_size = 0;
  m_host_compressed_state.clear();
  m_guest_raw_state.clear();
  m_guest_has_pending_state = false;
  m_guest_state_loaded = false;

  std::string host_addr;
  std::uint16_t udp_port = 0;
  if (ParseHostPort(endpoint, &host_addr, &udp_port))
  {
    m_guest_sync_in_progress = true;
    m_sync_status = "downloading_state";
    m_sync_stop.store(false);
    m_sync_thread = std::thread(&NetplaySession::GuestStateClientLoop, this, host_addr,
                                static_cast<std::uint16_t>(udp_port + 1));
  }
  else
  {
    m_guest_sync_in_progress = false;
    m_guest_state_loaded = true;
    m_sync_status = "no_state_sync";
  }
  return true;
}

void NetplaySession::Pump()
{
  std::lock_guard lock(m_mutex);
  if (m_beacon_pub)
    rnet_lan_beacon_publish_tick(m_beacon_pub);
  if (m_session)
    rnet_session_pump(m_session);
}

bool NetplaySession::TryAdmit()
{
  std::lock_guard lock(m_mutex);
  if (!m_session)
    return false;

  return rnet_session_try_admit(m_session, rnet_session_sim_tick(m_session)) != 0;
}

void NetplaySession::Advance()
{
  std::lock_guard lock(m_mutex);
  if (m_session)
    rnet_session_advance(m_session);
}

bool NetplaySession::BeginFrame(std::uint32_t core_frame)
{
  bool pace_sleep = false;
  {
    std::lock_guard lock(m_mutex);
    if (!m_session)
      return false;

    m_core_frame = core_frame;

    if (m_role == "guest" && !m_guest_state_loaded)
    {
      // Wait for initial save-state download & load on CoreThread before starting lockstep.
    }
    else
    {
      rnet_session_pump(m_session);

      if (rnet_session_try_admit(m_session, rnet_session_sim_tick(m_session)) != 0)
      {
        if (m_published_frames <= 1)
          NETPLAY_LOGI("BeginFrame admitted core_frame=%u published=%u", core_frame, m_published_frames);
        RNetSessionStats stats{};
        rnet_session_get_stats(m_session, &stats);
        pace_sleep = (stats.is_running && stats.remote_lead <= 1);
        m_frame_in_flight = true;
        if (!pace_sleep)
          return true;
      }
      else
      {
        if (rnet_session_peer_disconnected(m_session, 0) != 0)
        {
          m_last_error = "Peer disconnected";
          NETPLAY_LOGE("Peer disconnected at core_frame=%u", core_frame);
          LeaveLocked();
          return false;
        }

        rnet_session_wait_recv(m_session, 2);
        return false;
      }
    }
  }

  std::this_thread::sleep_for(std::chrono::milliseconds(2));
  return pace_sleep;
}

void NetplaySession::EndFrame(std::uint32_t core_frame)
{
  std::lock_guard lock(m_mutex);
  if (!m_session || !m_frame_in_flight)
    return;

  m_core_frame = core_frame;
  rnet_session_advance(m_session);
  m_frame_in_flight = false;

  if (m_published_frames > 0 && (m_published_frames % 300u) == 0u)
  {
    RNetSessionStats stats{};
    rnet_session_get_stats(m_session, &stats);
    NETPLAY_LOGI("Stats tick=%u core_frame=%u delay=%u lead=%d age_ms=%llu stall=%s",
                 stats.sim_tick, m_core_frame, stats.delay, stats.remote_lead,
                 static_cast<unsigned long long>(stats.last_peer_rx_age_ms),
                 rnet_admit_stall_name(stats.last_stall));
  }
}

void NetplaySession::Leave()
{
  StopSyncThreadsLocked();
  std::lock_guard lock(m_mutex);
  LeaveLocked();
}

void NetplaySession::StopSyncThreadsLocked()
{
  std::thread thread_to_join;
  {
    std::lock_guard lock(m_mutex);
    m_sync_stop.store(true);
    if (m_listen_fd >= 0)
    {
      ::shutdown(m_listen_fd, SHUT_RDWR);
      ::close(m_listen_fd);
      m_listen_fd = -1;
    }
    if (m_sync_thread.joinable())
      thread_to_join = std::move(m_sync_thread);
  }
  if (thread_to_join.joinable())
    thread_to_join.join();
}

void NetplaySession::LeaveLocked()
{
  if (m_beacon_pub)
    rnet_lan_beacon_close(&m_beacon_pub);
  if (m_beacon_sub)
    rnet_lan_beacon_close(&m_beacon_sub);

  if (!m_session)
    return;

  rnet_session_send_bye(m_session);
  rnet_session_destroy(m_session);
  m_session = nullptr;
  m_frame_in_flight = false;
  m_core_frame = 0;
  m_need_host_snapshot = false;
  m_host_raw_size = 0;
  m_host_compressed_state.clear();
  m_guest_sync_in_progress = false;
  m_guest_has_pending_state = false;
  m_guest_state_loaded = false;
  m_guest_raw_state.clear();
  m_sync_status.clear();
  m_role.clear();
}

bool NetplaySession::NeedsHostSnapshot() const
{
  std::lock_guard lock(m_mutex);
  return m_session != nullptr && m_role == "host" && m_need_host_snapshot;
}

void NetplaySession::SetHostSnapshot(const std::uint8_t* data, std::size_t size)
{
  if (!data || size == 0)
    return;

  uLongf comp_bound = compressBound(static_cast<uLong>(size));
  std::vector<std::uint8_t> compressed(comp_bound);
  const int zrc = compress2(compressed.data(), &comp_bound, data, static_cast<uLong>(size), 1);

  std::lock_guard lock(m_mutex);
  if (zrc != Z_OK)
  {
    NETPLAY_LOGE("SetHostSnapshot compress2 failed rc=%d", zrc);
    m_sync_status = "compress_failed";
    m_need_host_snapshot = false;
    return;
  }

  compressed.resize(static_cast<std::size_t>(comp_bound));
  m_host_raw_size = static_cast<std::uint32_t>(size);
  m_host_compressed_state = std::move(compressed);
  m_need_host_snapshot = false;
  m_sync_status = "state_ready";
  NETPLAY_LOGI("SetHostSnapshot raw=%u compressed=%zu", m_host_raw_size, m_host_compressed_state.size());
}

bool NetplaySession::TakePendingGuestSnapshot(std::vector<std::uint8_t>* out_raw_state)
{
  if (!out_raw_state)
    return false;

  std::lock_guard lock(m_mutex);
  if (!m_guest_has_pending_state)
    return false;

  *out_raw_state = std::move(m_guest_raw_state);
  m_guest_raw_state.clear();
  m_guest_has_pending_state = false;
  return true;
}

void NetplaySession::MarkGuestSnapshotLoaded()
{
  std::lock_guard lock(m_mutex);
  m_guest_state_loaded = true;
  m_sync_status = "state_loaded";
  NETPLAY_LOGI("MarkGuestSnapshotLoaded ok");
}

bool NetplaySession::IsGuestSyncPending() const
{
  std::lock_guard lock(m_mutex);
  return m_session != nullptr && m_role == "guest" && !m_guest_state_loaded;
}

void NetplaySession::HostStateServerLoop(std::uint16_t tcp_port)
{
  const int listen_fd = ::socket(AF_INET, SOCK_STREAM, 0);
  if (listen_fd < 0)
  {
    NETPLAY_LOGE("HostStateServerLoop socket failed errno=%d", errno);
    return;
  }

  int yes = 1;
  ::setsockopt(listen_fd, SOL_SOCKET, SO_REUSEADDR, &yes, sizeof(yes));

  sockaddr_in addr{};
  addr.sin_family = AF_INET;
  addr.sin_addr.s_addr = htonl(INADDR_ANY);
  addr.sin_port = htons(tcp_port);

  if (::bind(listen_fd, reinterpret_cast<const sockaddr*>(&addr), sizeof(addr)) != 0 || ::listen(listen_fd, 4) != 0)
  {
    NETPLAY_LOGE("HostStateServerLoop bind/listen(%u) failed errno=%d", static_cast<unsigned>(tcp_port), errno);
    ::close(listen_fd);
    return;
  }

  {
    std::lock_guard lock(m_mutex);
    m_listen_fd = listen_fd;
  }
  NETPLAY_LOGI("HostStateServerLoop listening on TCP %u", static_cast<unsigned>(tcp_port));

  while (!m_sync_stop.load())
  {
    pollfd pfd{};
    pfd.fd = listen_fd;
    pfd.events = POLLIN;
    const int prc = ::poll(&pfd, 1, 200);
    if (prc <= 0)
      continue;

    const int client_fd = ::accept(listen_fd, nullptr, nullptr);
    if (client_fd < 0)
      continue;

    std::uint32_t raw_size = 0;
    std::vector<std::uint8_t> payload;
    for (int tries = 0; tries < 100 && !m_sync_stop.load(); ++tries)
    {
      {
        std::lock_guard lock(m_mutex);
        if (!m_need_host_snapshot && !m_host_compressed_state.empty())
        {
          raw_size = m_host_raw_size;
          payload = m_host_compressed_state;
          break;
        }
      }
      std::this_thread::sleep_for(std::chrono::milliseconds(20));
    }

    if (!payload.empty())
    {
      const std::uint32_t header[3] = {
        htonl(kStateSyncMagic),
        htonl(raw_size),
        htonl(static_cast<std::uint32_t>(payload.size())),
      };
      if (SendAll(client_fd, header, sizeof(header)) && SendAll(client_fd, payload.data(), payload.size()))
      {
        std::lock_guard lock(m_mutex);
        m_sync_status = "state_sent";
        NETPLAY_LOGI("HostStateServerLoop sent state (%zu bytes)", payload.size());
      }
    }

    ::close(client_fd);
  }

  std::lock_guard lock(m_mutex);
  if (m_listen_fd == listen_fd)
  {
    ::close(listen_fd);
    m_listen_fd = -1;
  }
}

void NetplaySession::GuestStateClientLoop(std::string host, std::uint16_t tcp_port)
{
  char port_str[16];
  std::snprintf(port_str, sizeof(port_str), "%u", static_cast<unsigned>(tcp_port));

  addrinfo hints{};
  hints.ai_family = AF_INET;
  hints.ai_socktype = SOCK_STREAM;

  addrinfo* res = nullptr;
  if (::getaddrinfo(host.c_str(), port_str, &hints, &res) != 0 || !res)
  {
    std::lock_guard lock(m_mutex);
    m_guest_sync_in_progress = false;
    m_guest_state_loaded = true;
    m_sync_status = "resolve_failed";
    NETPLAY_LOGE("GuestStateClientLoop getaddrinfo failed for %s:%s", host.c_str(), port_str);
    return;
  }

  int fd = -1;
  for (int attempt = 0; attempt < 25 && !m_sync_stop.load(); ++attempt)
  {
    fd = ::socket(res->ai_family, res->ai_socktype, res->ai_protocol);
    if (fd >= 0)
    {
      if (::connect(fd, res->ai_addr, res->ai_addrlen) == 0)
        break;
      ::close(fd);
      fd = -1;
    }
    std::this_thread::sleep_for(std::chrono::milliseconds(100));
  }
  ::freeaddrinfo(res);

  if (fd < 0)
  {
    std::lock_guard lock(m_mutex);
    m_guest_sync_in_progress = false;
    m_guest_state_loaded = true;
    m_sync_status = "tcp_connect_failed";
    NETPLAY_LOGE("GuestStateClientLoop connect failed to %s:%s", host.c_str(), port_str);
    return;
  }

  std::uint32_t header[3] = {};
  bool ok = RecvAll(fd, header, sizeof(header));
  const std::uint32_t magic = ntohl(header[0]);
  const std::uint32_t raw_size = ntohl(header[1]);
  const std::uint32_t comp_size = ntohl(header[2]);

  std::vector<std::uint8_t> comp_buf;
  if (ok && magic == kStateSyncMagic && raw_size > 0 && raw_size <= 64u * 1024u * 1024u && comp_size > 0 &&
      comp_size <= 64u * 1024u * 1024u)
  {
    comp_buf.resize(comp_size);
    ok = RecvAll(fd, comp_buf.data(), comp_size);
  }
  else
  {
    ok = false;
  }
  ::close(fd);

  if (!ok)
  {
    std::lock_guard lock(m_mutex);
    m_guest_sync_in_progress = false;
    m_guest_state_loaded = true;
    m_sync_status = "state_recv_failed";
    NETPLAY_LOGE("GuestStateClientLoop recv failed");
    return;
  }

  std::vector<std::uint8_t> raw_buf(raw_size);
  uLongf dest_len = static_cast<uLongf>(raw_size);
  const int zrc = uncompress(raw_buf.data(), &dest_len, comp_buf.data(), static_cast<uLong>(comp_buf.size()));
  if (zrc != Z_OK || dest_len != raw_size)
  {
    std::lock_guard lock(m_mutex);
    m_guest_sync_in_progress = false;
    m_guest_state_loaded = true;
    m_sync_status = "decompress_failed";
    NETPLAY_LOGE("GuestStateClientLoop uncompress failed rc=%d", zrc);
    return;
  }

  std::lock_guard lock(m_mutex);
  m_guest_raw_state = std::move(raw_buf);
  m_guest_has_pending_state = true;
  m_guest_sync_in_progress = false;
  m_sync_status = "state_downloaded";
  NETPLAY_LOGI("GuestStateClientLoop downloaded %u bytes (raw %u)", comp_size, raw_size);
}

void NetplaySession::SetLocalButton(int button, bool pressed)
{
  if (button < 0 || button >= 16)
    return;

  std::lock_guard lock(m_mutex);
  const std::uint16_t mask = static_cast<std::uint16_t>(1u << static_cast<unsigned>(button));
  if (pressed)
    m_local_pad.buttons |= mask;
  else
    m_local_pad.buttons &= static_cast<std::uint16_t>(~mask);
}

void NetplaySession::SetLocalAxis(int axis, float value)
{
  if (axis < 0 || axis >= 4)
    return;

  const float clamped = std::clamp(value, -1.0f, 1.0f);
  const long quantized = std::lround((clamped + 1.0f) * 127.5f);
  const std::uint8_t u8_val = static_cast<std::uint8_t>(std::clamp(quantized, 0L, 255L));

  std::lock_guard lock(m_mutex);
  m_local_pad.axes[static_cast<std::size_t>(axis)] = u8_val;
}

bool NetplaySession::GetResolvedPad(int slot, NetplayPadState* out) const
{
  if (!out || slot < 0 || slot >= 2)
    return false;

  std::lock_guard lock(m_mutex);
  if (!m_session)
    return false;

  *out = m_resolved_pads[static_cast<std::size_t>(slot)];
  return true;
}

std::uint32_t NetplaySession::GetSessionId() const
{
  std::lock_guard lock(m_mutex);
  return m_session_id;
}

void NetplaySession::AnnounceLanEndpoint(const std::string& endpoint)
{
  std::lock_guard lock(m_mutex);
  if (endpoint.empty())
    return;

  if (!m_beacon_pub && rnet_lan_beacon_publish_open(&m_beacon_pub, 0) != 0)
  {
    NETPLAY_LOGE("AnnounceLanEndpoint: publish_open failed (errno=%d)", errno);
    m_beacon_pub = nullptr;
    return;
  }

  if (rnet_lan_beacon_publish_set(m_beacon_pub, "piratestation", endpoint.c_str(), "PirateStation") != 0)
  {
    NETPLAY_LOGE("AnnounceLanEndpoint: publish_set rejected endpoint=%s", endpoint.c_str());
    return;
  }

  rnet_lan_beacon_publish_tick(m_beacon_pub);
  NETPLAY_LOGI("AnnounceLanEndpoint: broadcasting %s", endpoint.c_str());
}

std::string NetplaySession::DiscoverLanHost()
{
  std::lock_guard lock(m_mutex);
  if (!m_beacon_sub && rnet_lan_beacon_listen_open(&m_beacon_sub, 0) != 0)
  {
    m_beacon_sub = nullptr;
    return {};
  }

  rnet_lan_beacon_listen_pump(m_beacon_sub);
  const int count = rnet_lan_beacon_count(m_beacon_sub);
  if (count <= 0)
    return {};

  RNetLanBeaconRoom room{};
  if (rnet_lan_beacon_get(m_beacon_sub, 0, &room) == 1 && room.endpoint[0] != '\0')
    return std::string(room.endpoint);

  return {};
}

bool NetplaySession::IsActive() const
{
  std::lock_guard lock(m_mutex);
  return m_session != nullptr;
}

std::string NetplaySession::GetStatus() const
{
  std::lock_guard lock(m_mutex);
  if (!m_session)
    return m_last_error.empty() ? "idle" : "error\t" + m_last_error;

  RNetSessionStats stats{};
  rnet_session_get_stats(m_session, &stats);

  const char* stall = rnet_admit_stall_name(stats.last_stall);
  char result[512];
  std::snprintf(result, sizeof(result),
                "role=%s\tsession_id=0x%08x\trunning=%d\ttick=%u\tcore_frame=%u\tdelay=%u\tstall=%s\tsync=%s\tremote_lead=%d\tpeer_age_ms=%llu\tpublished=%u",
                m_role.c_str(), m_session_id, stats.is_running, stats.sim_tick, m_core_frame, stats.delay,
                stall ? stall : "unknown", m_sync_status.empty() ? "none" : m_sync_status.c_str(),
                stats.remote_lead, static_cast<unsigned long long>(stats.last_peer_rx_age_ms), m_published_frames);
  return result;
}

} // namespace AndroidNetplay
