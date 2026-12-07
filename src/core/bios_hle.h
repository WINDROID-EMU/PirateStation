// SPDX-FileCopyrightText: 2026 DuckStation Contributors
// SPDX-License-Identifier: CC-BY-NC-ND-4.0

#pragma once

#include "bios.h"
#include "types.h"

class StateWrapper;

namespace CPU {
struct Registers;
}

namespace BIOS::HLE {

/// Returns true if the HLE BIOS is currently active.
bool IsActive();

/// Enables or disables the HLE BIOS.
void SetActive(bool active);

/// Returns a synthetic BIOS::ImageInfo for the HLE BIOS.
const ImageInfo* GetImageInfo();

/// Populates a 512KB stub ROM image with HLE trap instructions.
Image CreateStubImage();

/// Resets internal HLE kernel state (events, threads, heap, devices).
void Reset();

/// Saves or loads HLE kernel state for save states.
bool DoState(StateWrapper& sw);

/// Handles a MIPS `break` instruction if it is an HLE BIOS trap.
/// Returns true if handled (CPU::g_state.npc has been updated).
bool HandleBreak(u32 cause_bits, u32 epc, u32 instruction_bits, CPU::Registers& regs);

} // namespace BIOS::HLE
