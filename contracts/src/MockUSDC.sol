// SPDX-License-Identifier: MIT
pragma solidity 0.8.28;

import {ERC20} from "@openzeppelin/contracts/token/ERC20/ERC20.sol";
import {Ownable} from "@openzeppelin/contracts/access/Ownable.sol";

/// @notice Test-only USD Coin approximation for local Anvil and public testnet demonstrations.
/// @dev This contract must never be presented as, or deployed as, a production stablecoin.
contract MockUSDC is ERC20, Ownable {
    uint8 private constant TOKEN_DECIMALS = 6;

    error MintToZeroAddress();

    constructor() ERC20("SentinelPay Mock USD Coin", "mUSDC") Ownable(msg.sender) {}

    function decimals() public pure override returns (uint8) {
        return TOKEN_DECIMALS;
    }

    /// @notice Mints test funds. Restricted to the deployer-owned local test environment.
    function mint(address account, uint256 amount) external onlyOwner {
        if (account == address(0)) {
            revert MintToZeroAddress();
        }

        _mint(account, amount);
    }
}
