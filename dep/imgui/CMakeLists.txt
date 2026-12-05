set(SRCS
  include/imconfig.h
  include/imgui.h
  include/imgui_internal.h
  include/imgui_stdlib.h
  include/imstb_textedit.h
  src/imgui.cpp
  src/imgui_demo.cpp
  src/imgui_draw.cpp
  src/imgui_stdlib.cpp
  src/imgui_tables.cpp
  src/imgui_widgets.cpp
  src/imstb_rectpack.h
  src/imstb_truetype.h
)

if(NOT ANDROID)
  list(APPEND SRCS
    include/dyn_freetype.h
    include/dyn_plutosvg.h
    include/imgui_freetype.h
    src/imgui_freetype.cpp
  )
endif()

add_library(imgui ${SRCS})
target_include_directories(imgui PRIVATE
  "${CMAKE_CURRENT_SOURCE_DIR}/include"
  "${CMAKE_CURRENT_SOURCE_DIR}/src"
)
if(NOT ANDROID)
  get_target_property(FREETYPE_INCLUDE_DIRS freetype INTERFACE_INCLUDE_DIRECTORIES)
  get_target_property(PLUTOSVG_INCLUDE_DIRS plutosvg::plutosvg INTERFACE_INCLUDE_DIRECTORIES)
  target_include_directories(imgui PRIVATE
    "${FREETYPE_INCLUDE_DIRS}"
    "${PLUTOSVG_INCLUDE_DIRS}"
  )
endif()
target_include_directories(imgui INTERFACE "${CMAKE_CURRENT_SOURCE_DIR}/include")
