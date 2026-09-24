// SPDX-License-Identifier: MIT
pragma solidity 0.8.28;

import {Ownable} from "@openzeppelin/contracts/access/Ownable.sol";
import {Test} from "forge-std/Test.sol";

import {MockUSDC} from "../src/MockUSDC.sol";

contract MockUSDCTest is Test {
    MockUSDC private token;
    address private recipient = makeAddr("recipient");
    address private untrustedCaller = makeAddr("untrustedCaller");

    function setUp() external {
        token = new MockUSDC();
    }

    function testMintByOwnerUsesSixDecimals() external {
        uint256 amount = 125_000_000;

        token.mint(recipient, amount);

        assertEq(token.decimals(), 6);
        assertEq(token.balanceOf(recipient), amount);
        assertEq(token.totalSupply(), amount);
    }

    function testMintRevertsForNonOwner() external {
        vm.expectRevert(
            abi.encodeWithSelector(Ownable.OwnableUnauthorizedAccount.selector, untrustedCaller)
        );

        vm.prank(untrustedCaller);
        token.mint(recipient, 1);
    }

    function testMintRevertsForZeroAddress() external {
        vm.expectRevert(MockUSDC.MintToZeroAddress.selector);

        token.mint(address(0), 1);
    }
}
