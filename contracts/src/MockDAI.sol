// SPDX-License-Identifier: MIT
pragma solidity 0.8.28;

import {ERC20} from "@openzeppelin/contracts/token/ERC20/ERC20.sol";
import {Ownable} from "@openzeppelin/contracts/access/Ownable.sol";

/// @notice Second test-only ERC20 fixture used to prove token-agnostic deposit indexing.
/// @dev This contract is local/testnet evidence only and is not a production stablecoin.
contract MockDAI is ERC20, Ownable {
    error MintToZeroAddress();

    constructor() ERC20("SentinelPay Mock DAI", "mDAI") Ownable(msg.sender) {}

    function mint(address account, uint256 amount) external onlyOwner {
        if (account == address(0)) {
            revert MintToZeroAddress();
        }

        _mint(account, amount);
    }
}
