#pragma once

#include <cstring>
#include <memory>
#include <string>
#include <vector>

#define JNIEXPORT
#define JNICALL
using jlong = long long;
using jint = int;
using jsize = int;
using jbyte = signed char;

struct FakeJavaObject { std::string text; };
using jobject = FakeJavaObject *;
using jclass = jobject;
using jstring = jobject;
using jbyteArray = jobject;
using jfieldID = jobject;
using jmethodID = jobject;

// Only the string/exception operations used by the real JNI translation unit.
struct JNIEnv {
    std::string exception;
    std::vector<std::unique_ptr<FakeJavaObject>> locals;

    jobject value(const std::string &text) {
        locals.emplace_back(new FakeJavaObject{text});
        return locals.back().get();
    }
    jclass FindClass(const char *name) { return value(name); }
    jfieldID GetStaticFieldID(jclass, const char *, const char *) { return value(""); }
    jobject GetStaticObjectField(jclass, jfieldID) { return value(""); }
    jmethodID GetMethodID(jclass, const char *name, const char *) { return value(name); }
    jobject CallObjectMethod(jobject object, jmethodID, jobject) { return value(object->text); }
    bool ExceptionCheck() { return !exception.empty(); }
    jsize GetArrayLength(jbyteArray bytes) { return static_cast<jsize>(bytes->text.size()); }
    void GetByteArrayRegion(jbyteArray bytes, jsize start, jsize size, jbyte *target) {
        std::memcpy(target, bytes->text.data() + start, size);
    }
    void DeleteLocalRef(jobject) {}
    jbyteArray NewByteArray(jsize size) { return value(std::string(size, '\0')); }
    void SetByteArrayRegion(jbyteArray bytes, jsize start, jsize size, const jbyte *source) {
        std::memcpy(bytes->text.data() + start, source, size);
    }
    jobject NewObject(jclass, jmethodID, jbyteArray bytes, jobject) { return value(bytes->text); }
    void ThrowNew(jclass, const char *message) { exception = message; }
};
