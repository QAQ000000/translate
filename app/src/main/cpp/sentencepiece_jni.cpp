#include <jni.h>

#include "sentencepiece/src/sentencepiece_processor.h"

#include <cstdint>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

namespace {

void append_utf8(std::string &output, uint32_t code_point) {
    if (code_point <= 0x7f) {
        output.push_back(static_cast<char>(code_point));
    } else if (code_point <= 0x7ff) {
        output.push_back(static_cast<char>(0xc0 | (code_point >> 6)));
        output.push_back(static_cast<char>(0x80 | (code_point & 0x3f)));
    } else if (code_point <= 0xffff) {
        output.push_back(static_cast<char>(0xe0 | (code_point >> 12)));
        output.push_back(static_cast<char>(0x80 | ((code_point >> 6) & 0x3f)));
        output.push_back(static_cast<char>(0x80 | (code_point & 0x3f)));
    } else {
        output.push_back(static_cast<char>(0xf0 | (code_point >> 18)));
        output.push_back(static_cast<char>(0x80 | ((code_point >> 12) & 0x3f)));
        output.push_back(static_cast<char>(0x80 | ((code_point >> 6) & 0x3f)));
        output.push_back(static_cast<char>(0x80 | (code_point & 0x3f)));
    }
}

std::string get_utf8(JNIEnv *env, jstring value) {
    if (value == nullptr) {
        return {};
    }
    const jsize length = env->GetStringLength(value);
    const jchar *chars = env->GetStringChars(value, nullptr);
    if (chars == nullptr) {
        throw std::runtime_error("无法读取 SentencePiece 字符串");
    }
    std::string result;
    result.reserve(static_cast<size_t>(length) * 3);
    for (jsize index = 0; index < length; ++index) {
        uint32_t code_point = chars[index];
        if (code_point >= 0xd800 && code_point <= 0xdbff) {
            if (index + 1 < length && chars[index + 1] >= 0xdc00
                    && chars[index + 1] <= 0xdfff) {
                code_point = 0x10000
                        + ((code_point - 0xd800) << 10)
                        + (chars[++index] - 0xdc00);
            } else {
                code_point = 0xfffd;
            }
        } else if (code_point >= 0xdc00 && code_point <= 0xdfff) {
            code_point = 0xfffd;
        }
        append_utf8(result, code_point);
    }
    env->ReleaseStringChars(value, chars);
    return result;
}

jstring new_java_string(JNIEnv *env, const std::string &utf8) {
    std::vector<jchar> utf16;
    utf16.reserve(utf8.size());
    size_t index = 0;
    while (index < utf8.size()) {
        const uint8_t first = static_cast<uint8_t>(utf8[index]);
        uint32_t code_point = 0xfffd;
        size_t count = 1;
        uint32_t minimum = 0;
        if (first <= 0x7f) {
            code_point = first;
        } else if ((first & 0xe0) == 0xc0) {
            code_point = first & 0x1f;
            count = 2;
            minimum = 0x80;
        } else if ((first & 0xf0) == 0xe0) {
            code_point = first & 0x0f;
            count = 3;
            minimum = 0x800;
        } else if ((first & 0xf8) == 0xf0) {
            code_point = first & 0x07;
            count = 4;
            minimum = 0x10000;
        }

        bool valid = count > 1 && index + count <= utf8.size();
        if (count == 1 && first <= 0x7f) {
            valid = true;
        }
        if (valid && count > 1) {
            for (size_t offset = 1; offset < count; ++offset) {
                const uint8_t continuation = static_cast<uint8_t>(utf8[index + offset]);
                if ((continuation & 0xc0) != 0x80) {
                    valid = false;
                    break;
                }
                code_point = (code_point << 6) | (continuation & 0x3f);
            }
            valid = valid && code_point >= minimum && code_point <= 0x10ffff
                    && !(code_point >= 0xd800 && code_point <= 0xdfff);
        }
        if (!valid) {
            code_point = 0xfffd;
            count = 1;
        }
        index += count;
        if (code_point <= 0xffff) {
            utf16.push_back(static_cast<jchar>(code_point));
        } else {
            code_point -= 0x10000;
            utf16.push_back(static_cast<jchar>(0xd800 + (code_point >> 10)));
            utf16.push_back(static_cast<jchar>(0xdc00 + (code_point & 0x3ff)));
        }
    }
    static const jchar empty = 0;
    return env->NewString(utf16.empty() ? &empty : utf16.data(),
                          static_cast<jsize>(utf16.size()));
}

void throw_illegal_state(JNIEnv *env, const std::string &message) {
    jclass exception = env->FindClass("java/lang/IllegalStateException");
    if (exception != nullptr) {
        env->ThrowNew(exception, message.c_str());
    }
}

sentencepiece::SentencePieceProcessor &processor(jlong handle) {
    auto *value = reinterpret_cast<sentencepiece::SentencePieceProcessor *>(handle);
    if (value == nullptr) {
        throw std::runtime_error("SentencePiece tokenizer 已关闭");
    }
    return *value;
}

}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_app_lingualive_caption_SentencePieceTokenizer_nativeOpen(
        JNIEnv *env, jclass, jstring model_path) {
    try {
        std::unique_ptr<sentencepiece::SentencePieceProcessor> value(
                new sentencepiece::SentencePieceProcessor());
        const auto status = value->Load(get_utf8(env, model_path));
        if (!status.ok()) {
            throw std::runtime_error("无法加载 SentencePiece 模型：" + status.ToString());
        }
        return reinterpret_cast<jlong>(value.release());
    } catch (const std::exception &error) {
        throw_illegal_state(env, error.what());
        return 0L;
    }
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_app_lingualive_caption_SentencePieceTokenizer_nativeEncodePieces(
        JNIEnv *env, jclass, jlong handle, jstring text) {
    try {
        std::vector<std::string> pieces;
        const auto status = processor(handle).Encode(get_utf8(env, text), &pieces);
        if (!status.ok()) {
            throw std::runtime_error("SentencePiece 分词失败：" + status.ToString());
        }
        jclass string_class = env->FindClass("java/lang/String");
        jobjectArray result = env->NewObjectArray(
                static_cast<jsize>(pieces.size()), string_class, nullptr);
        if (result == nullptr) {
            throw std::runtime_error("无法分配 SentencePiece token 数组");
        }
        for (size_t index = 0; index < pieces.size(); ++index) {
            jstring piece = new_java_string(env, pieces[index]);
            env->SetObjectArrayElement(result, static_cast<jsize>(index), piece);
            env->DeleteLocalRef(piece);
        }
        return result;
    } catch (const std::exception &error) {
        throw_illegal_state(env, error.what());
        return nullptr;
    }
}

extern "C" JNIEXPORT jstring JNICALL
Java_app_lingualive_caption_SentencePieceTokenizer_nativeDecode(
        JNIEnv *env, jclass, jlong handle, jobjectArray token_pieces) {
    try {
        if (token_pieces == nullptr) {
            return new_java_string(env, "");
        }
        const jsize length = env->GetArrayLength(token_pieces);
        std::vector<std::string> pieces;
        pieces.reserve(static_cast<size_t>(length));
        for (jsize index = 0; index < length; ++index) {
            jstring piece = static_cast<jstring>(env->GetObjectArrayElement(token_pieces, index));
            pieces.push_back(get_utf8(env, piece));
            env->DeleteLocalRef(piece);
        }
        std::string text;
        const auto status = processor(handle).Decode(pieces, &text);
        if (!status.ok()) {
            throw std::runtime_error("SentencePiece 解码失败：" + status.ToString());
        }
        return new_java_string(env, text);
    } catch (const std::exception &error) {
        throw_illegal_state(env, error.what());
        return nullptr;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_app_lingualive_caption_SentencePieceTokenizer_nativeClose(
        JNIEnv *, jclass, jlong handle) {
    delete reinterpret_cast<sentencepiece::SentencePieceProcessor *>(handle);
}
