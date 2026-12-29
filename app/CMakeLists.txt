cmake_minimum_required(VERSION 3.18)
project(n2nlite C)

set(CMAKE_C_STANDARD 11)

set(N2N_VERSION 3.0.0)
set(N2N_OSNAME "android")

include(TestBigEndian)
TEST_BIG_ENDIAN(UIP_CONF_BYTE_ORDER)
if(${UIP_CONF_BYTE_ORDER} EQUAL 1)
    set(UIP_CONF_BYTE_ORDER UIP_BIG_ENDIAN)
else()
    set(UIP_CONF_BYTE_ORDER UIP_LITTLE_ENDIAN)
endif()

set(OPENSSL_ROOT_DIR src/main/jniLibs/${ANDROID_ABI})
set(OPENSSL_LIBRARIES_DIR "${OPENSSL_ROOT_DIR}")
set(OPENSSL_INCLUDE_DIR "${OPENSSL_ROOT_DIR}/include")
link_directories(${OPENSSL_LIBRARIES_DIR})

add_compile_definitions(
        __ANDROID_NDK__
        CMAKE_BUILD
        N2N_HAVE_AES
        HAVE_OPENSSL_1_1
        UIP_CONF_BYTE_ORDER=${UIP_CONF_BYTE_ORDER}
        N2N_VERSION="${N2N_VERSION}"
        N2N_OSNAME="${N2N_OSNAME}"
        PACKAGE_VERSION="${N2N_VERSION}"
        PACKAGE_OSNAME="${N2N_OSNAME}"
        GIT_RELEASE=""
)

include_directories(
        src/main/cpp
        src/main/cpp/edge_jni
        src/main/cpp/slog
        src/main/cpp/tun2tap
        src/main/cpp/uip
        src/main/cpp/n2n_v3/include
        ${OPENSSL_INCLUDE_DIR}
)

# uIP + tun2tap (TUN IP packets <-> Ethernet frames with ARP)
add_library(uip SHARED
        src/main/cpp/uip/uip.c
        src/main/cpp/uip/uip_arp.c
        src/main/cpp/tun2tap/tun2tap.c
)

add_library(slog SHARED src/main/cpp/slog/slog.c)
target_link_libraries(slog log)

# n2n v3 edge, patched by the hin2n project to use an Android VPN fd
add_library(edge_v3 SHARED
        src/main/cpp/n2n_v3/src/n2n.c
        src/main/cpp/n2n_v3/src/edge_management.c
        src/main/cpp/n2n_v3/src/curve25519.c
        src/main/cpp/n2n_v3/src/auth.c
        src/main/cpp/n2n_v3/src/edge_utils.c
        src/main/cpp/n2n_v3/src/wire.c
        src/main/cpp/n2n_v3/src/minilzo.c
        src/main/cpp/n2n_v3/src/speck.c
        src/main/cpp/n2n_v3/src/pearson.c
        src/main/cpp/n2n_v3/src/tf.c
        src/main/cpp/n2n_v3/src/header_encryption.c
        src/main/cpp/n2n_v3/src/transform_null.c
        src/main/cpp/n2n_v3/src/transform_tf.c
        src/main/cpp/n2n_v3/src/transform_aes.c
        src/main/cpp/n2n_v3/src/transform_speck.c
        src/main/cpp/n2n_v3/src/transform_cc20.c
        src/main/cpp/n2n_v3/src/cc20.c
        src/main/cpp/n2n_v3/src/aes.c
        src/main/cpp/n2n_v3/src/network_traffic_filter.c
        src/main/cpp/n2n_v3/src/sn_selection.c
        src/main/cpp/n2n_v3/src/random_numbers.c
        src/main/cpp/edge_jni/tuntap_android_v2.c
        src/main/cpp/edge_jni/edge_android_v2.c
)
target_compile_options(edge_v3 PRIVATE -DN2N_V3)
target_link_libraries(edge_v3 uip crypto)

# JNI bridge
add_library(edge_jni SHARED src/main/cpp/edge_jni/edge_jni.c)
target_link_libraries(edge_jni edge_v3 slog crypto)
