cmake_minimum_required(VERSION 3.22.1)
project(minebot_node_bridge LANGUAGES CXX)

set(NODE_MOBILE_ROOT "${CMAKE_CURRENT_LIST_DIR}/../../../nodejs-mobile")
set(NODE_LIBRARY "${CMAKE_CURRENT_LIST_DIR}/../jniLibs/arm64-v8a/libnode.so")
if(NOT EXISTS "${NODE_LIBRARY}")
    message(FATAL_ERROR "Missing pinned nodejs-mobile ARM64 library. Run scripts/prepare-node-android.sh first.")
endif()
if(NOT EXISTS "${NODE_MOBILE_ROOT}/include/node/node.h")
    message(FATAL_ERROR "Missing nodejs-mobile headers. Run scripts/prepare-node-android.sh first.")
endif()

add_library(node SHARED IMPORTED GLOBAL)
set_target_properties(node PROPERTIES IMPORTED_LOCATION "${NODE_LIBRARY}")

add_library(minebot_node_bridge SHARED node_bridge.cpp)
target_include_directories(minebot_node_bridge PRIVATE "${NODE_MOBILE_ROOT}/include/node")
target_compile_features(minebot_node_bridge PRIVATE cxx_std_20)
target_link_libraries(minebot_node_bridge PRIVATE node log)
