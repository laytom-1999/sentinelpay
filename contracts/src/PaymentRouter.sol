// SPDX-License-Identifier: MIT
pragma solidity 0.8.28;

import {IERC20} from "@openzeppelin/contracts/token/ERC20/IERC20.sol";
import {SafeERC20} from "@openzeppelin/contracts/token/ERC20/utils/SafeERC20.sol";

/// @notice Stateless test-payment router that transfers pre-approved ERC-20 funds to a recipient.
/// @dev This MVP deliberately has no custody, upgrade, swap, fee, withdrawal, or cross-chain capability.
contract PaymentRouter {
    using SafeERC20 for IERC20;

    error RecipientMustNotBeZeroAddress();
    error AmountMustBePositive();

    event PaymentExecuted(
        address indexed payer,
        address indexed token,
        address indexed recipient,
        uint256 amount,
        bytes32 paymentReference
    );

    function pay(IERC20 token, address recipient, uint256 amount, bytes32 paymentReference) external {
        if (recipient == address(0)) {
            revert RecipientMustNotBeZeroAddress();
        }
        if (amount == 0) {
            revert AmountMustBePositive();
        }

        token.safeTransferFrom(msg.sender, recipient, amount);
        emit PaymentExecuted(msg.sender, address(token), recipient, amount, paymentReference);
    }
}
