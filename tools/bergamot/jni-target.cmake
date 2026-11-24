# Included by project(bergamot_translator); deferred until upstream defines its
# library targets. This also replaces the JNI source in older local PoC trees.
function(lingualive_bergamot_jni_target)
    get_filename_component(jni_source
        "${CMAKE_CURRENT_FUNCTION_LIST_DIR}/../../app/src/main/cpp/bergamot_jni.cpp"
        ABSOLUTE)
    if(TARGET lingualive_bergamot)
        set_property(TARGET lingualive_bergamot PROPERTY SOURCES "${jni_source}")
    else()
        add_library(lingualive_bergamot SHARED "${jni_source}")
        target_link_libraries(lingualive_bergamot PRIVATE bergamot-translator android log)
    endif()
    target_link_options(lingualive_bergamot PRIVATE "-Wl,-z,max-page-size=16384")
    message(STATUS "LinguaLive Bergamot JNI source: ${jni_source}")
endfunction()

cmake_language(DEFER CALL lingualive_bergamot_jni_target)
