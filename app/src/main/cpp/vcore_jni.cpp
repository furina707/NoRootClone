#include <jni.h>
#include <android/log.h>

extern "C" int vfs_install(const char *target_package,
                           const char *virtual_data_dir,
                           const char *virtual_external_dir);

extern "C" JNIEXPORT void JNICALL
Java_com_furina_norootclone_sandbox_HiddenApi_unsealNative(JNIEnv *env, jclass /*clazz*/) {
    // JNI 的 GetMethodID 不受 Java 层隐藏 API 反射黑名单限制
    jclass vm_runtime = env->FindClass("dalvik/system/VMRuntime");
    if (vm_runtime == nullptr) {
        env->ExceptionClear();
        return;
    }
    jmethodID get_runtime = env->GetStaticMethodID(vm_runtime, "getRuntime",
                                                   "()Ldalvik/system/VMRuntime;");
    jmethodID set_exemptions = env->GetMethodID(vm_runtime, "setHiddenApiExemptions",
                                                "([Ljava/lang/String;)V");
    if (get_runtime == nullptr || set_exemptions == nullptr) {
        env->ExceptionClear();
        return;
    }
    jobject runtime = env->CallStaticObjectMethod(vm_runtime, get_runtime);
    jclass string_cls = env->FindClass("java/lang/String");
    jobjectArray arr = env->NewObjectArray(1, string_cls, env->NewStringUTF("L"));
    env->CallVoidMethod(runtime, set_exemptions, arr);
    if (env->ExceptionCheck()) env->ExceptionClear();
}

extern "C" JNIEXPORT jint JNICALL
Java_com_furina_norootclone_sandbox_VfsRedirect_installNative(
        JNIEnv *env, jclass /*clazz*/,
        jstring target_package, jstring virtual_data_dir, jstring virtual_external_dir) {
    const char *pkg = env->GetStringUTFChars(target_package, nullptr);
    const char *data = env->GetStringUTFChars(virtual_data_dir, nullptr);
    const char *ext = env->GetStringUTFChars(virtual_external_dir, nullptr);
    int hooked = vfs_install(pkg, data, ext);
    env->ReleaseStringUTFChars(target_package, pkg);
    env->ReleaseStringUTFChars(virtual_data_dir, data);
    env->ReleaseStringUTFChars(virtual_external_dir, ext);
    return hooked;
}
