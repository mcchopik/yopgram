# SPDX-License-Identifier: GPL-2.0-or-later
# Include after defining the tmessages target, then attach YOPGRAM_PLUGIN_SOURCES with target_sources.
set(YOPGRAM_PLUGIN_SOURCES
    "${CMAKE_CURRENT_LIST_DIR}/plugin_runtime.cpp"
    "${CMAKE_CURRENT_LIST_DIR}/yougram_jni.cpp")
set_source_files_properties(${YOPGRAM_PLUGIN_SOURCES} PROPERTIES
    COMPILE_OPTIONS "-std=c++17;-fexceptions;-fno-fast-math;-fvisibility=hidden")
# The existing tmessages target already links dl and pthread functionality through Android libc.
