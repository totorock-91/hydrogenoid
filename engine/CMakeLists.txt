# Hydrogenoid audio engine (C++17). Built by Gradle for Android (Oboe) and for
# the desktop app (miniaudio); also usable stand-alone for the engine tests:
#   cmake -S engine -B build/engine -DH2_BUILD_TESTS=ON && cmake --build build/engine
cmake_minimum_required(VERSION 3.22.1)
project(h2engine C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_C_STANDARD 99)
if(NOT CMAKE_BUILD_TYPE)
    set(CMAKE_BUILD_TYPE Release)
endif()

option(H2_BUILD_TESTS "Build the engine test program (desktop only)" OFF)
# H2_SANITIZE=address (ASan + UBSan) ou thread (TSan) : tests sous sanitizers (CI).
set(H2_SANITIZE "" CACHE STRING "Sanitizers des tests : address, thread ou vide")

set(H2_CORE_SOURCES
    src/engine.cpp
    src/log.cpp
    src/sample.cpp
    src/wav_writer.cpp
    src/decoders.c
)

# Décodeurs tiers (dr_wav, dr_flac, stb_vorbis) : sur un fichier corrompu, des sommes d'entiers
# signés peuvent déborder (trouvé par le fuzzing sous UBSan). -fwrapv rend ce débordement défini
# (bouclage : un son faux, sans plus) au lieu d'un comportement indéfini exploité par l'optimiseur.
set(H2_DECODER_FLAGS -fwrapv)
if(H2_SANITIZE STREQUAL "address")
    list(APPEND H2_DECODER_FLAGS -fno-sanitize=signed-integer-overflow)
endif()
set_source_files_properties(src/decoders.c PROPERTIES COMPILE_OPTIONS "${H2_DECODER_FLAGS}")

if(ANDROID)
    add_library(h2engine SHARED ${H2_CORE_SOURCES} src/jni_bridge.cpp src/audio_device_oboe.cpp)
    find_package(oboe REQUIRED CONFIG)
    target_link_libraries(h2engine oboe::oboe android log)
    target_compile_options(h2engine PRIVATE -O2 -Wall -Wno-unused-function)
else()
    # En-têtes JNI : -DH2_JNI_INCLUDE, sinon le JDK de JAVA_HOME (comme le fait
    # Gradle), sinon FindJNI de CMake. Sans eux, seuls les tests du moteur se
    # construisent (ils n'utilisent pas JNI).
    if(NOT H2_JNI_INCLUDE AND DEFINED ENV{JAVA_HOME})
        set(H2_JNI_INCLUDE "$ENV{JAVA_HOME}/include")
    endif()
    if(NOT H2_JNI_INCLUDE OR NOT EXISTS "${H2_JNI_INCLUDE}/jni.h")
        find_package(JNI QUIET)
        if(JAVA_INCLUDE_PATH AND EXISTS "${JAVA_INCLUDE_PATH}/jni.h")
            set(H2_JNI_INCLUDE "${JAVA_INCLUDE_PATH}")
        endif()
    endif()

    if(H2_JNI_INCLUDE AND EXISTS "${H2_JNI_INCLUDE}/jni.h")
        add_library(h2engine SHARED ${H2_CORE_SOURCES} src/jni_bridge.cpp src/audio_device_miniaudio.cpp)
        # jni_md.h for Windows is provided here so that the DLL can be cross-compiled on Linux.
        if(WIN32)
            target_include_directories(h2engine PRIVATE ${H2_JNI_INCLUDE} ${CMAKE_CURRENT_SOURCE_DIR}/jni_win32)
            target_link_options(h2engine PRIVATE -static -static-libgcc -static-libstdc++)
            set_target_properties(h2engine PROPERTIES PREFIX "")
        else()
            target_include_directories(h2engine PRIVATE ${H2_JNI_INCLUDE} ${H2_JNI_INCLUDE}/linux)
            target_link_libraries(h2engine PRIVATE dl pthread m)
            target_link_options(h2engine PRIVATE -static-libgcc -static-libstdc++)
        endif()
        target_compile_options(h2engine PRIVATE -O2 -Wall -Wno-unused-function)
    elseif(H2_BUILD_TESTS)
        message(WARNING "jni.h introuvable (définissez JAVA_HOME, JDK 21) : seuls les tests du moteur sont construits.")
    else()
        message(FATAL_ERROR "jni.h introuvable : définissez JAVA_HOME (JDK 21) ou passez -DH2_JNI_INCLUDE=<jdk>/include.")
    endif()

    if(H2_BUILD_TESTS)
        set(H2_TEST_FLAGS -O2 -Wall -Wno-unused-function)
        set(H2_TEST_LINK "")
        if(H2_SANITIZE STREQUAL "address")
            set(H2_TEST_FLAGS -O1 -g -Wall -Wno-unused-function -fno-omit-frame-pointer
                -fsanitize=address,undefined -fno-sanitize-recover=undefined)
            set(H2_TEST_LINK -fsanitize=address,undefined)
        elseif(H2_SANITIZE STREQUAL "thread")
            set(H2_TEST_FLAGS -O1 -g -Wall -Wno-unused-function -fsanitize=thread)
            set(H2_TEST_LINK -fsanitize=thread)
        endif()
        foreach(t h2engine_tests h2engine_robustness)
            if(t STREQUAL "h2engine_tests")
                add_executable(${t} tests/engine_tests.cpp ${H2_CORE_SOURCES})
            else()
                add_executable(${t} tests/robustness_tests.cpp ${H2_CORE_SOURCES})
            endif()
            target_include_directories(${t} PRIVATE src)
            target_link_libraries(${t} PRIVATE pthread m)
            target_compile_options(${t} PRIVATE ${H2_TEST_FLAGS})
            target_link_options(${t} PRIVATE ${H2_TEST_LINK})
        endforeach()
    endif()
endif()
