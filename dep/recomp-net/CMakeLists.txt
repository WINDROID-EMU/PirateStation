cmake_minimum_required(VERSION 3.16)
project(recomp_net VERSION 0.1.0 LANGUAGES C)

option(RNET_ENABLE_ICE "Enable ICE transport via libjuice" OFF)
option(RNET_BUILD_EXAMPLES "Build recomp-net examples" OFF)
option(RNET_BUILD_TESTS "Build recomp-net tests" OFF)

set(RNET_SOURCES
  src/auth/rnet_auth.c
  src/auth/rnet_open_url.c
  src/auth/rnet_sha256.c
  src/chat/rnet_chat_filter.c
  src/chat/rnet_chat_report.c
  src/ice/rnet_ice_agent.c
  src/ice/rnet_ice_state.c
  src/input/rnet_input_contract.c
  src/input/rnet_input_hist.c
  src/input/rnet_rings.c
  src/lobby/rnet_ice_rtt.c
  src/lobby/rnet_ice_xfer.c
  src/lobby/rnet_lan_beacon.c
  src/lobby/rnet_lan_direct.c
  src/lobby/rnet_lan_lobby.c
  src/lobby/rnet_lan_room.c
  src/lobby/rnet_lobby_client.c
  src/lobby/rnet_rtt_probe.c
  src/lobby_ws/rnet_sha1.c
  src/lobby_ws/rnet_ws.c
  src/nat/rnet_host_ice.c
  src/nat/rnet_host_relay.c
  src/nat/rnet_sig_hold.c
  src/platform/rnet_address.c
  src/platform/rnet_platform.c
  src/platform/rnet_stun.c
  src/protocol/rnet_protocol.c
  src/rollback/rnet_hash_confirm.c
  src/rollback/rnet_rb_driver.c
  src/rollback/rnet_rb_quorum.c
  src/rollback/rnet_rollback.c
  src/sched/rnet_sched.c
  src/session/rnet_session.c
  src/transport/rnet_netsim.c
  src/transport/rnet_transport.c
)

add_library(recomp_net STATIC ${RNET_SOURCES})
add_library(recomp_net::recomp_net ALIAS recomp_net)

target_compile_features(recomp_net PUBLIC c_std_11)
set_target_properties(recomp_net PROPERTIES
  C_STANDARD 11
  C_STANDARD_REQUIRED ON
  C_EXTENSIONS ON
)

target_include_directories(recomp_net
  PUBLIC
    "${CMAKE_CURRENT_SOURCE_DIR}/include"
  PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}/src"
)

if(WIN32)
  target_link_libraries(recomp_net PUBLIC ws2_32 iphlpapi)
else()
  find_package(Threads REQUIRED)
  target_link_libraries(recomp_net PUBLIC Threads::Threads)
endif()

if(RNET_ENABLE_ICE)
  list(APPEND CMAKE_MODULE_PATH "${CMAKE_CURRENT_SOURCE_DIR}/cmake")
  find_package(Libjuice REQUIRED)
  target_compile_definitions(recomp_net PUBLIC RNET_ENABLE_ICE=1)
  target_link_libraries(recomp_net PRIVATE Libjuice::Libjuice)
endif()
