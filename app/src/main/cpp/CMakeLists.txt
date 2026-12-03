cmake_minimum_required(VERSION 3.22.1)
project(vokadr_denoise C)

set(RN ${CMAKE_CURRENT_SOURCE_DIR}/rnnoise)
add_library(vokadr_denoise SHARED
        vokadr_denoise_jni.c
        ${RN}/src/denoise.c
        ${RN}/src/rnn.c
        ${RN}/src/rnn_data.c
        ${RN}/src/rnn_reader.c
        ${RN}/src/pitch.c
        ${RN}/src/kiss_fft.c
        ${RN}/src/celt_lpc.c)
target_include_directories(vokadr_denoise PRIVATE ${RN}/include ${RN}/src)
target_compile_definitions(vokadr_denoise PRIVATE RNNOISE_BUILD)
target_compile_options(vokadr_denoise PRIVATE -Wno-unused-function -Wno-unused-variable)
target_link_libraries(vokadr_denoise m log)
