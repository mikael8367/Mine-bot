#include <jni.h>

#include <cstdint>
#include <string>
#include <utility>
#include <vector>
#include <unistd.h>

#include "node.h"

namespace {
constexpr size_t kMaxArgumentBytes = 1024 * 1024;
constexpr size_t kMaxWorkingDirectoryBytes = 4096;

// JNI's GetStringUTFChars returns modified UTF-8 (including a non-standard NUL encoding).
// Convert UTF-16 to ordinary UTF-8 for POSIX paths and Node argv, rejecting malformed input.
bool ToUtf8(JNIEnv *env, jstring value, std::string *output) {
    if (value == nullptr || output == nullptr) return false;
    const jsize length = env->GetStringLength(value);
    if (env->ExceptionCheck()) return false;
    const jchar *chars = env->GetStringChars(value, nullptr);
    if (chars == nullptr) return false;

    bool valid = true;
    try {
        for (jsize index = 0; index < length && valid; ++index) {
            uint32_t codepoint = chars[index];
            if (codepoint == 0) {
                valid = false;
                break;
            }
            if (codepoint >= 0xD800 && codepoint <= 0xDBFF) {
                if (index + 1 >= length || chars[index + 1] < 0xDC00 || chars[index + 1] > 0xDFFF) {
                    valid = false;
                    break;
                }
                codepoint = 0x10000 + ((codepoint - 0xD800) << 10) + (chars[++index] - 0xDC00);
            } else if (codepoint >= 0xDC00 && codepoint <= 0xDFFF) {
                valid = false;
                break;
            }

            if (codepoint <= 0x7F) {
                output->push_back(static_cast<char>(codepoint));
            } else if (codepoint <= 0x7FF) {
                output->push_back(static_cast<char>(0xC0 | (codepoint >> 6)));
                output->push_back(static_cast<char>(0x80 | (codepoint & 0x3F)));
            } else if (codepoint <= 0xFFFF) {
                output->push_back(static_cast<char>(0xE0 | (codepoint >> 12)));
                output->push_back(static_cast<char>(0x80 | ((codepoint >> 6) & 0x3F)));
                output->push_back(static_cast<char>(0x80 | (codepoint & 0x3F)));
            } else {
                output->push_back(static_cast<char>(0xF0 | (codepoint >> 18)));
                output->push_back(static_cast<char>(0x80 | ((codepoint >> 12) & 0x3F)));
                output->push_back(static_cast<char>(0x80 | ((codepoint >> 6) & 0x3F)));
                output->push_back(static_cast<char>(0x80 | (codepoint & 0x3F)));
            }
        }
    } catch (...) {
        env->ReleaseStringChars(value, chars);
        throw;
    }
    env->ReleaseStringChars(value, chars);
    if (!valid) output->clear();
    return valid;
}
}  // namespace

extern "C" JNIEXPORT jint JNICALL
Java_com_mikael_minebot_AndroidNodeRuntime_nativeStart(
        JNIEnv *env, jobject /* instance */, jobjectArray java_arguments, jstring java_working_directory) {
    try {
        if (java_arguments == nullptr || java_working_directory == nullptr) return -2;
        const jsize count = env->GetArrayLength(java_arguments);
        if (env->ExceptionCheck()) return -3;
        if (count < 2 || count > 128) return -2;

        std::vector<std::string> values;
        values.reserve(static_cast<size_t>(count));
        size_t total_bytes = 0;
        for (jsize index = 0; index < count; ++index) {
            auto argument = static_cast<jstring>(env->GetObjectArrayElement(java_arguments, index));
            if (argument == nullptr) return env->ExceptionCheck() ? -3 : -2;
            std::string value;
            const bool converted = ToUtf8(env, argument, &value);
            env->DeleteLocalRef(argument);
            if (!converted) return env->ExceptionCheck() ? -3 : -2;
            if (value.size() > kMaxArgumentBytes - total_bytes) return -2;
            total_bytes += value.size();
            values.emplace_back(std::move(value));
        }

        std::string working_directory;
        if (!ToUtf8(env, java_working_directory, &working_directory)) {
            return env->ExceptionCheck() ? -3 : -2;
        }
        if (working_directory.empty() || working_directory.size() > kMaxWorkingDirectoryBytes) return -2;

        std::vector<char *> argv;
        argv.reserve(values.size());
        for (std::string &value : values) argv.push_back(value.data());

        // node::Start owns Node's event loop until the Android socket bridge exits.
        // Keep the process working directory at the extracted app-private project root.
        char previous_directory[4096];
        const bool have_previous_directory = getcwd(previous_directory, sizeof(previous_directory)) != nullptr;
        if (chdir(working_directory.c_str()) != 0) return -4;
        int result;
        try {
            result = node::Start(static_cast<int>(argv.size()), argv.data());
        } catch (...) {
            if (have_previous_directory) chdir(previous_directory);
            throw;
        }
        if (have_previous_directory) chdir(previous_directory);
        return static_cast<jint>(result);
    } catch (...) {
        // No C++ exception may cross a JNI boundary.
        return -5;
    }
}
