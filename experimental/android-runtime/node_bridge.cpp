#include <jni.h>

#include <string>
#include <vector>
#include <unistd.h>

#include "node.h"

extern "C" JNIEXPORT jint JNICALL
Java_com_mikael_minebot_AndroidNodeRuntime_nativeStart(
        JNIEnv *env, jobject /* instance */, jobjectArray java_arguments, jstring java_working_directory) {
    if (java_arguments == nullptr || java_working_directory == nullptr) return -2;

    const jsize count = env->GetArrayLength(java_arguments);
    if (count < 2 || count > 128) return -2;

    std::vector<std::string> values;
    values.reserve(static_cast<size_t>(count));
    for (jsize index = 0; index < count; ++index) {
        auto argument = static_cast<jstring>(env->GetObjectArrayElement(java_arguments, index));
        if (argument == nullptr) return -2;
        const char *utf = env->GetStringUTFChars(argument, nullptr);
        if (utf == nullptr) {
            env->DeleteLocalRef(argument);
            return -3;
        }
        values.emplace_back(utf);
        env->ReleaseStringUTFChars(argument, utf);
        env->DeleteLocalRef(argument);
        if (values.back().find('\0') != std::string::npos) return -2;
    }

    const char *directory_utf = env->GetStringUTFChars(java_working_directory, nullptr);
    if (directory_utf == nullptr) return -3;
    const std::string working_directory(directory_utf);
    env->ReleaseStringUTFChars(java_working_directory, directory_utf);
    if (working_directory.empty() || working_directory.find('\0') != std::string::npos) return -2;

    std::vector<char *> argv;
    argv.reserve(values.size());
    for (std::string &value : values) argv.push_back(value.data());

    // node::Start owns Node's event loop until the Android socket bridge exits.
    // Keep the process working directory at the extracted app-private project root.
    char previous_directory[4096];
    const bool have_previous_directory = getcwd(previous_directory, sizeof(previous_directory)) != nullptr;
    if (chdir(working_directory.c_str()) != 0) return -4;

    const int result = node::Start(static_cast<int>(argv.size()), argv.data());

    if (have_previous_directory) chdir(previous_directory);
    return static_cast<jint>(result);
}
