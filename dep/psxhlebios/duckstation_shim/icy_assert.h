#pragma once
#include <cstdlib>
#define dbg_check(cond, ...) do { (void)(cond); } while (0)
#define rel_check(cond, ...) do { (void)(cond); } while (0)
#define dbg_abort(...) do { std::abort(); } while (0)
