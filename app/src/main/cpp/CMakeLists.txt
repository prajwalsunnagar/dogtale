cmake_minimum_required(VERSION 3.22.1)
project(dogtale_llama LANGUAGES C CXX)

include(FetchContent)

# Keep the native engine pinned so builds are reproducible.
set(LLAMA_CPP_COMMIT 9835ebd03ce75497e8c6ab04397d1ef4a5c47ebe)

# Avoid a network Git update every time Android Studio reconfigures or cleans.
# The pinned revision is fetched on first configure and then reused from the
# local FetchContent checkout. This prevents clean/reconfigure from invoking
# Git's checkout/reset path on Windows.
set(FETCHCONTENT_UPDATES_DISCONNECTED ON)

set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)

FetchContent_Declare(
    llama_cpp
    GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
    GIT_TAG ${LLAMA_CPP_COMMIT}
    GIT_SHALLOW FALSE
    GIT_CONFIG core.longpaths=true
)
FetchContent_MakeAvailable(llama_cpp)

add_library(dogtale_llama SHARED llama_jni.cpp)
target_compile_features(dogtale_llama PRIVATE cxx_std_17)

# Align the final JNI library's ELF LOAD segments for Android 16 KB page-size
# devices. The larger maximum page size remains compatible with 4 KB devices.
target_link_options(dogtale_llama PRIVATE
    "-Wl,-z,max-page-size=16384"
)

target_link_libraries(dogtale_llama PRIVATE llama log)
